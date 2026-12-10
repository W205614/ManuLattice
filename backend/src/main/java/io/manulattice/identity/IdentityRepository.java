package io.manulattice.identity;

import static io.manulattice.identity.IdentityTypes.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class IdentityRepository {
    private static final String MEMBER_SELECT = """
            SELECT m.account_id, a.username, m.subject_type, m.supplier_id, m.active, m.version,
                   ARRAY(SELECT r.role_code FROM membership_role r
                         WHERE (r.factory_id, r.account_id) = (m.factory_id, m.account_id)
                         ORDER BY r.role_code) AS roles
            FROM factory_membership m JOIN account a ON a.id = m.account_id
            """;
    private static final RowMapper<Account> ACCOUNT = (row, index) -> new Account(
            row.getObject("id", UUID.class), row.getString("username"), row.getString("password_hash"),
            row.getBoolean("active"), SubjectType.valueOf(row.getString("subject_type")));
    private static final RowMapper<Membership> MEMBER = (row, index) -> new Membership(
            row.getObject("account_id", UUID.class), row.getString("username"),
            SubjectType.valueOf(row.getString("subject_type")), row.getObject("supplier_id", UUID.class),
            row.getBoolean("active"), row.getLong("version"), roles(row));
    private final JdbcTemplate jdbc;

    IdentityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Account> findAccount(String username) {
        return jdbc.query("SELECT * FROM account WHERE username = ?", ACCOUNT, username).stream().findFirst();
    }

    Optional<Account> findAccount(UUID id, boolean lock) {
        String sql = "SELECT * FROM account WHERE id = ?";
        if (lock) {
            sql += " FOR SHARE";
        }
        return jdbc.query(sql, ACCOUNT, id).stream().findFirst();
    }

    void lockForEnrollment(UUID id) {
        jdbc.queryForList("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE", UUID.class, id);
    }

    boolean insertAccount(Account account) {
        return jdbc.update("""
                INSERT INTO account(id, username, password_hash, subject_type) VALUES (?, ?, ?, ?)
                ON CONFLICT (username) DO NOTHING
                """, account.id(), account.username(), account.hash(), account.subjectType().name()) == 1;
    }

    List<FactoryAccess> factories(UUID accountId) {
        return jdbc.query("""
                SELECT f.*, ARRAY(SELECT r.role_code FROM membership_role r
                                   WHERE (r.factory_id, r.account_id) = (m.factory_id, m.account_id)) AS roles
                FROM factory_membership m JOIN factory f ON f.id = m.factory_id
                WHERE m.account_id = ? AND m.active ORDER BY f.code
                """, (row, index) -> access(factory(row), roles(row)), accountId);
    }

    Optional<FactoryAccess> factoryAccess(UUID factoryId, UUID accountId) {
        return jdbc.query("""
                SELECT f.*, ARRAY(SELECT r.role_code FROM membership_role r
                                   WHERE (r.factory_id, r.account_id) = (m.factory_id, m.account_id)) AS roles
                FROM factory_membership m JOIN factory f ON f.id = m.factory_id
                WHERE f.id = ? AND m.account_id = ? AND m.active
                """, (row, index) -> access(factory(row), roles(row)), factoryId, accountId).stream().findFirst();
    }

    void lockMember(UUID factoryId, UUID accountId, boolean change) {
        String sql = "SELECT account_id FROM factory_membership WHERE factory_id = ? AND account_id = ?";
        jdbc.queryForList(sql + (change ? " FOR UPDATE" : " FOR SHARE"), UUID.class, factoryId, accountId);
    }

    Optional<Membership> findMember(UUID factoryId, UUID accountId) {
        return jdbc.query(MEMBER_SELECT + " WHERE m.factory_id = ? AND m.account_id = ?",
                MEMBER, factoryId, accountId).stream().findFirst();
    }

    List<Membership> members(UUID factoryId, int offset, int size) {
        return jdbc.query(MEMBER_SELECT + """
                WHERE m.factory_id = ? ORDER BY a.username, m.account_id LIMIT ? OFFSET ?
                """, MEMBER, factoryId, size, offset);
    }

    void insertMembership(UUID factoryId, Account account, UUID supplierId, Set<Role> roles) {
        jdbc.update("""
                INSERT INTO factory_membership(factory_id, account_id, subject_type, supplier_id)
                VALUES (?, ?, ?, ?)
                """, factoryId, account.id(), account.subjectType().name(), supplierId);
        insertRoles(factoryId, account.id(), account.subjectType(), roles);
    }

    void changeMembership(UUID factoryId, Membership member, Set<Role> roles, boolean active) {
        jdbc.update("""
                UPDATE factory_membership SET active = ?, version = version + 1 WHERE factory_id = ? AND account_id = ?
                """, active, factoryId, member.id());
        jdbc.update("DELETE FROM membership_role WHERE factory_id = ? AND account_id = ?", factoryId, member.id());
        if (active) {
            insertRoles(factoryId, member.id(), member.subjectType(), roles);
        }
    }

    private void insertRoles(UUID factoryId, UUID accountId, SubjectType subjectType, Set<Role> roles) {
        for (Role role : roles) {
            jdbc.update("""
                    INSERT INTO membership_role(factory_id, account_id, subject_type, role_code) VALUES (?, ?, ?, ?)
                    """, factoryId, accountId, subjectType.name(), role.name());
        }
    }

    boolean supplierExists(UUID factoryId, UUID supplierId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM supplier WHERE factory_id = ? AND id = ?)",
                Boolean.class, factoryId, supplierId));
    }

    void audit(UUID factoryId, UUID actor, String action, UUID object, long version, UUID requestId, String summary) {
        jdbc.update("""
                INSERT INTO audit_event(id, factory_id, actor_id, action, object_id, object_version, request_id, summary)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                """, UUID.randomUUID(), factoryId, actor, action, object, version, requestId, summary);
    }

    List<AuditEvent> auditEvents(UUID factoryId, int offset, int size) {
        return jdbc.query("""
                SELECT e.*, a.username FROM audit_event e JOIN account a ON a.id = e.actor_id
                WHERE e.factory_id = ? ORDER BY e.occurred_at DESC, e.id DESC LIMIT ? OFFSET ?
                """, (row, index) -> new AuditEvent(row.getObject("id", UUID.class),
                row.getObject("actor_id", UUID.class), row.getString("username"), row.getString("action"),
                row.getObject("object_id", UUID.class), row.getLong("object_version"),
                row.getObject("occurred_at", OffsetDateTime.class), row.getObject("request_id", UUID.class),
                row.getString("summary")), factoryId, size, offset);
    }

    static Factory factory(ResultSet row) throws SQLException {
        return new Factory(row.getObject("id", UUID.class), row.getString("code"),
                row.getString("name"), row.getString("time_zone"));
    }

    private static FactoryAccess access(Factory factory, Set<Role> roles) {
        var actions = new HashSet<String>();
        if (roles.contains(Role.IDENTITY_ADMIN)) actions.addAll(Set.of("MANAGE_MEMBERS", "VIEW_AUDIT"));
        if (roles.contains(Role.PURCHASER)) actions.addAll(Set.of("MASTER_DATA", "PURCHASE"));
        if (roles.contains(Role.PURCHASE_APPROVER)) actions.add("PURCHASE_APPROVAL");
        if (roles.contains(Role.SUPPLIER)) actions.add("SUPPLIER_ORDERS");
        if (roles.contains(Role.WAREHOUSE)) actions.addAll(Set.of("RECEIVING", "STOCK_OPERATIONS"));
        if (roles.contains(Role.INVENTORY_APPROVER)) actions.add("STOCK_APPROVAL");
        if (roles.contains(Role.QUALITY_INSPECTOR)) actions.add("IQC_ENTRY");
        if (roles.contains(Role.QUALITY_APPROVER)) actions.add("IQC_APPROVAL");
        if (roles.contains(Role.SALES)) actions.addAll(Set.of("SALES_ORDERS", "SALES_SETUP"));
        if (roles.contains(Role.PLANNER)) actions.addAll(Set.of("SALES_VIEW", "PRODUCTION_PLAN", "PRODUCTION_SETUP"));
        if (roles.contains(Role.PURCHASER)) actions.add("SALES_VIEW");
        if (roles.contains(Role.OPERATOR)) actions.add("PRODUCTION_EXECUTE");
        if (roles.contains(Role.WAREHOUSE)) actions.addAll(Set.of("PRODUCTION_MATERIAL", "SHIPMENT"));
        if (roles.contains(Role.QUALITY_INSPECTOR)) actions.add("FQC_ENTRY");
        if (roles.contains(Role.QUALITY_APPROVER)) actions.add("FQC_APPROVAL");
        if (roles.contains(Role.QUALITY_INSPECTOR)) actions.addAll(Set.of("QUALITY_ENTRY","CORRECTION_ENTRY"));
        if (roles.contains(Role.QUALITY_APPROVER)) actions.addAll(Set.of("QUALITY_APPROVAL","CORRECTION_REVIEW"));
        if (roles.contains(Role.SUPPLIER)) actions.add("CORRECTION_REPLY");
        if (roles.contains(Role.MAINTENANCE)) actions.addAll(Set.of("MAINTENANCE_WRITE","MAINTENANCE_VIEW"));
        if (roles.contains(Role.PLANNER)) actions.add("MAINTENANCE_VIEW");
        if (roles.contains(Role.OPERATOR)) actions.addAll(Set.of("MAINTENANCE_VIEW","MAINTENANCE_REPORT","PRODUCTION_EXCEPTION"));
        if (roles.contains(Role.WAREHOUSE)) actions.addAll(Set.of("MAINTENANCE_VIEW","MAINTENANCE_SPARES"));
        if (roles.contains(Role.ANALYST)) actions.add("OPERATIONS_REPORT");
        if (roles.stream().anyMatch(Set.of(Role.QUALITY_INSPECTOR,Role.QUALITY_APPROVER,Role.INVESTIGATOR)::contains)) {
            actions.add("QUALITY_INVESTIGATION");
        }
        if (roles.contains(Role.PLANNER)) actions.add("DELIVERY_INVESTIGATION");
        if (roles.stream().anyMatch(Set.of(Role.PLANNER,Role.WAREHOUSE,Role.OPERATOR,
                Role.QUALITY_INSPECTOR,Role.QUALITY_APPROVER,Role.INVESTIGATOR)::contains)) actions.add("TRACE");
        return new FactoryAccess(factory, roles, actions);
    }

    List<InvestigationUsageRow> investigationUsage(UUID factoryId, String zone, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query("""
                WITH runs AS (
                    SELECT (occurred_at AT TIME ZONE ?)::date AS day, summary->>'scenario' AS scenario,
                           summary->>'model' AS model, summary#>>'{usage,estimate,tariff,currency}' AS currency,
                           (summary#>>'{usage,inputTokens}')::numeric AS input,
                           (summary#>>'{usage,cachedInputTokens}')::numeric AS cached,
                           (summary#>>'{usage,outputTokens}')::numeric AS output,
                           (summary#>>'{usage,estimate,amount}')::numeric AS cost,
                           summary#>>'{usage,estimate,kind}' AS estimate_kind, summary->>'usageState' AS usage_state
                    FROM audit_event WHERE factory_id=? AND action='INVESTIGATION_REVIEWED'
                        AND occurred_at>=? AND occurred_at<?
                ), classified AS (
                    SELECT *, COALESCE(usage_state, CASE WHEN input>0 OR output>0 THEN 'MEASURED' ELSE 'UNKNOWN' END) AS state
                    FROM runs
                )
                SELECT day, scenario, model, currency, count(*) AS investigations,
                       count(*) FILTER (WHERE state='MEASURED') AS measured,
                       count(*) FILTER (WHERE state='NOT_CALLED') AS not_called,
                       count(*) FILTER (WHERE state='UNKNOWN') AS unknown_usage,
                       sum(input) FILTER (WHERE state='MEASURED') AS input, sum(cached) AS cached,
                       sum(output) FILTER (WHERE state='MEASURED') AS output, sum(cost) AS cost,
                       count(*) FILTER (WHERE estimate_kind='UNCACHED_UPPER_BOUND') AS upper_bounds,
                       count(*) FILTER (WHERE cost IS NULL AND state<>'NOT_CALLED') AS unknown_cost
                FROM classified GROUP BY day, scenario, model, currency ORDER BY day DESC, scenario, model, currency
                """, (row,index)->new InvestigationUsageRow(row.getObject("day", LocalDate.class),row.getString("scenario"),
                row.getString("model"),row.getString("currency"),row.getLong("investigations"),row.getLong("measured"),
                row.getLong("not_called"),row.getLong("unknown_usage"),row.getString("input"),row.getString("cached"),
                row.getString("output"),row.getString("cost"),row.getLong("upper_bounds"),row.getLong("unknown_cost")),zone,factoryId,start,end);
    }

    private static Set<Role> roles(ResultSet row) throws SQLException {
        var roles = EnumSet.noneOf(Role.class);
        var array = row.getArray("roles");
        try {
            for (String name : (String[]) array.getArray()) {
                roles.add(Role.valueOf(name));
            }
        } finally {
            array.free();
        }
        return roles;
    }
}
