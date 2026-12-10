package io.manulattice.identity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class IdentityTypes {
    static final Pattern USERNAME = Pattern.compile("[a-z][a-z0-9_.-]{2,63}");

    static boolean validPassword(String password) {
        return password != null && !password.isBlank()
                && password.codePointCount(0, password.length()) >= 12
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    enum SubjectType { INTERNAL, SUPPLIER }

    public enum Role {
        IDENTITY_ADMIN, SALES, PLANNER, PURCHASER, PURCHASE_APPROVER, WAREHOUSE,
        INVENTORY_APPROVER, OPERATOR, QUALITY_INSPECTOR, QUALITY_APPROVER,
        MAINTENANCE, ANALYST, INVESTIGATOR, SUPPLIER
    }

    record Account(UUID id, String username, String hash, boolean active, SubjectType subjectType) {}

    record Factory(UUID id, String code, String name, String timeZone) {}

    record FactoryAccess(Factory factory, Set<Role> roles, Set<String> allowedActions) {}

    record Session(UUID id, String username, SubjectType subjectType, List<FactoryAccess> factories) {}

    record Membership(UUID id, String username, SubjectType subjectType, UUID supplierId,
                      boolean active, long version, Set<Role> roles) {}

    record AuditEvent(UUID id, UUID actorId, String actorUsername, String action, UUID objectId,
                      long objectVersion, OffsetDateTime occurredAt, UUID requestId, String summary) {}
    record InvestigationUsageReport(LocalDate from, LocalDate to, List<InvestigationUsageRow> rows) {}
    record InvestigationUsageRow(LocalDate date, String scenario, String model, String currency,
                                 long investigations, long measured, long notCalled, long unknownUsage,
                                 String inputTokens, String cachedInputTokens, String outputTokens,
                                 String estimatedCost, long upperBounds, long unknownCost) {}
}
