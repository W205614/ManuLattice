package io.manulattice.identity;

import static io.manulattice.identity.IdentityTypes.*;

import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.support.TransactionTemplate;

public final class InstallationCommand {
    private static final Pattern FACTORY_CODE = Pattern.compile("[a-z][a-z0-9-]{1,31}");

    private InstallationCommand() {}

    public static void run(String[] arguments) {
        if (("migrate".equals(arguments[0]) && arguments.length != 1)
                || ("bootstrap".equals(arguments[0]) && arguments.length != 5)) {
            throw new IllegalArgumentException("Use migrate or bootstrap <factory-code> <factory-name> <time-zone> <username>.");
        }
        try (var context = new SpringApplicationBuilder(CommandConfiguration.class)
                .web(WebApplicationType.NONE).logStartupInfo(false).run()) {
            var config = context.getEnvironment();
            var dataSource = new PGSimpleDataSource();
            dataSource.setUrl(config.getRequiredProperty("spring.datasource.url"));
            dataSource.setUser(config.getRequiredProperty("spring.datasource.username"));
            dataSource.setPassword(config.getRequiredProperty("spring.datasource.password"));
            dataSource.setConnectTimeout(5);
            if ("migrate".equals(arguments[0])) {
                Flyway.configure().dataSource(dataSource).defaultSchema("app").schemas("app")
                        .createSchemas(false).cleanDisabled(true).load().migrate();
                return;
            }
            var transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
            var jdbc = new JdbcTemplate(dataSource);
            var password = config.getRequiredProperty("bootstrap.password");
            var result = transaction.execute(status -> bootstrap(
                    jdbc, arguments[1], arguments[2], arguments[3], arguments[4], password));
            System.out.println(result);
        }
    }

    static String bootstrap(JdbcTemplate jdbc, String code, String name, String timeZone, String username, String password) {
        if (!FACTORY_CODE.matcher(code).matches() || name.isBlank() || name.length() > 100
                || !ZoneId.getAvailableZoneIds().contains(timeZone) || !USERNAME.matcher(username).matches()
                || !validPassword(password)) {
            throw new IllegalArgumentException("Invalid factory, IANA time zone, username or password.");
        }
        jdbc.execute("SELECT pg_advisory_xact_lock(513173701)");
        var existing = jdbc.query("""
                SELECT f.name, f.time_zone, a.username FROM factory f
                LEFT JOIN installation i ON f.id = i.factory_id
                LEFT JOIN account a ON a.id = i.administrator_id
                WHERE f.code = ?
                """, (row, index) -> name.equals(row.getString("name"))
                && timeZone.equals(row.getString("time_zone")) && username.equals(row.getString("username")), code);
        if (!existing.isEmpty()) {
            if (existing.getFirst()) {
                return "Already initialized: " + code;
            }
            throw new IllegalStateException("Factory code is already in use with different initialization parameters.");
        }

        var factoryId = UUID.randomUUID();
        var repository = new IdentityRepository(jdbc);
        var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        var account = new Account(UUID.randomUUID(), username, encoder.encode(password), true, SubjectType.INTERNAL);
        if (!repository.insertAccount(account)) {
            throw new IllegalStateException("Administrator username is already in use.");
        }
        jdbc.update("INSERT INTO factory(id, code, name, time_zone) VALUES (?, ?, ?, ?)", factoryId, code, name, timeZone);
        repository.insertMembership(factoryId, account, null, Set.of(Role.IDENTITY_ADMIN));
        jdbc.update("INSERT INTO installation(factory_id, administrator_id) VALUES (?, ?)", factoryId, account.id());
        repository.audit(factoryId, account.id(), "FACTORY_INITIALIZED", factoryId, 1, UUID.randomUUID(),
                "{\"role\": \"IDENTITY_ADMIN\"}");
        return "Initialized: " + code;
    }

    @Configuration(proxyBeanMethods = false)
    static class CommandConfiguration {}
}
