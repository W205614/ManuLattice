package io.manulattice.operations;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization.Scope;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
public class BusinessCommands {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public BusinessCommands(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt once(Scope scope, String command, UUID key, Object intent, Supplier<Receipt> write) {
        String hash = hash(intent);
        var factory = scope.factory();
        var actor = scope.actor();
        int claimed = jdbc.update("""
                INSERT INTO command_receipt(factory_id, actor_id, command, idempotency_key, request_hash)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, factory, actor, command, key, hash);
        if (claimed == 0) {
            return jdbc.queryForObject("""
                    SELECT request_hash, result_id, result_version FROM command_receipt
                    WHERE (factory_id, actor_id, command, idempotency_key) = (?, ?, ?, ?)
                    """, (row, index) -> {
                if (!hash.equals(row.getString("request_hash"))) {
                    throw ApiException.conflict("IDEMPOTENCY_CONFLICT", "此请求键已用于不同的操作内容。");
                }
                return new Receipt(row.getObject("result_id", UUID.class), row.getLong("result_version"));
            }, factory, actor, command, key);
        }
        var result = write.get();
        jdbc.update("""
                UPDATE command_receipt SET result_id = ?, result_version = ?
                WHERE (factory_id, actor_id, command, idempotency_key) = (?, ?, ?, ?)
                """, result.id(), result.version(), factory, actor, command, key);
        return result;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt audit(Scope scope, String action, UUID object, long version, UUID requestId, Object summary) {
        jdbc.update("""
                INSERT INTO audit_event(id, factory_id, actor_id, action, object_id, object_version, request_id, summary)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                """, UUID.randomUUID(), scope.factory(), scope.actor(), action, object, version, requestId,
                json.writeValueAsString(summary));
        return new Receipt(object, version);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> receipt(Scope scope, String command, UUID key) {
        return jdbc.query("""
                SELECT result_id, result_version FROM command_receipt
                WHERE factory_id=? AND actor_id=? AND command=? AND idempotency_key=? AND result_id IS NOT NULL
                """, (row, index) -> new Receipt(row.getObject("result_id", UUID.class), row.getLong("result_version")),
                scope.factory(), scope.actor(), command, key).stream().findFirst();
    }

    private String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JVM does not support SHA-256", error);
        }
    }

    public record Receipt(UUID id, long version) {}
}
