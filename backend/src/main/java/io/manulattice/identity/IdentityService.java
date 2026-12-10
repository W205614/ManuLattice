package io.manulattice.identity;

import static io.manulattice.identity.IdentityTypes.*;

import io.manulattice.http.ApiException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class IdentityService {
    private final IdentityRepository repository;
    private final PasswordEncoder passwords;
    private final ObjectMapper json;

    IdentityService(IdentityRepository repository, PasswordEncoder passwords, ObjectMapper json) {
        this.repository = repository;
        this.passwords = passwords;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Session session(UUID principal) {
        var account = requireAccount(principal, false);
        return new Session(account.id(), account.username(), account.subjectType(), repository.factories(account.id()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FactoryAccess workspace(UUID principal, UUID factoryId) {
        requireAccount(principal, false);
        return access(principal, factoryId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Membership> members(UUID principal, UUID factoryId, int offset, int size) {
        requireAccount(principal, false);
        requireAdmin(principal, factoryId);
        return repository.members(factoryId, offset, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<AuditEvent> audit(UUID principal, UUID factoryId, int offset, int size) {
        requireAccount(principal, false);
        requireAdmin(principal, factoryId);
        return repository.auditEvents(factoryId, offset, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InvestigationUsageReport investigationUsage(UUID principal, UUID factoryId, LocalDate from, LocalDate to) {
        requireAccount(principal, false);
        var zone=ZoneId.of(requireAdmin(principal, factoryId).factory().timeZone());
        var end=to==null?LocalDate.now(zone):to;
        var start=from==null?end.minusDays(6):from;
        if(start.isAfter(end)||end.isAfter(start.plusDays(90))) {
            throw ApiException.invalid("请选择有效的日期范围，最多 91 天。");
        }
        return new InvestigationUsageReport(start,end,repository.investigationUsage(factoryId,zone.getId(),
                start.atStartOfDay(zone).toOffsetDateTime(),end.plusDays(1).atStartOfDay(zone).toOffsetDateTime()));
    }

    @Transactional
    public Membership createMember(UUID principal, UUID factoryId, String username, String password,
                                   SubjectType subjectType, UUID supplierId, Set<Role> roles, UUID requestId) {
        if (!validPassword(password)) {
            throw ApiException.invalid("口令至少 12 个字符，UTF-8 编码后最多 72 字节。");
        }
        validateRoles(subjectType, roles);
        if ((subjectType == SubjectType.SUPPLIER) != (supplierId != null)) {
            throw ApiException.invalid("供应商账号必须关联本厂供应商。");
        }
        requireAccount(principal, true);
        repository.lockMember(factoryId, principal, false);
        requireAdmin(principal, factoryId);
        if (supplierId != null && !repository.supplierExists(factoryId, supplierId)) {
            throw ApiException.notFound();
        }
        var account = new Account(UUID.randomUUID(), username, passwords.encode(password), true, subjectType);
        if (!repository.insertAccount(account)) {
            throw ApiException.conflict("USERNAME_UNAVAILABLE", "此用户名不可用。");
        }
        repository.insertMembership(factoryId, account, supplierId, roles);
        var member = repository.findMember(factoryId, account.id()).orElseThrow();
        audit(factoryId, principal, "MEMBER_CREATED", null, member, requestId);
        return member;
    }

    @Transactional
    public Membership linkMember(UUID principal, UUID factoryId, String username, Set<Role> roles, UUID requestId) {
        validateRoles(SubjectType.INTERNAL, roles);
        requireAccount(principal, false);
        requireAdmin(principal, factoryId);
        var target = repository.findAccount(username)
                .filter(account -> account.active() && account.subjectType() == SubjectType.INTERNAL)
                .orElseThrow(ApiException::notFound);
        lockAccounts(principal, target.id(), true);
        lockMemberships(principal, target.id(), factoryId);
        requireAdmin(principal, factoryId);
        requireAccount(target.id(), false);

        if (repository.findMember(factoryId, target.id()).isPresent()) {
            throw ApiException.conflict("MEMBERSHIP_EXISTS", "此账号已有成员记录，请在成员列表中变更授权。");
        }
        repository.insertMembership(factoryId, target, null, roles);
        var member = repository.findMember(factoryId, target.id()).orElseThrow();
        audit(factoryId, principal, "MEMBER_LINKED", null, member, requestId);
        return member;
    }

    @Transactional
    public Membership changeMember(UUID principal, UUID factoryId, UUID target, long version,
                                   boolean active, Set<Role> roles, UUID requestId) {
        requireAccount(principal, false);
        requireAdmin(principal, factoryId);
        if (principal.equals(target)) {
            throw ApiException.conflict("SELF_MEMBERSHIP_CHANGE", "请由本厂另一名管理员变更此授权。");
        }
        if (repository.findMember(factoryId, target).isEmpty()) {
            throw ApiException.notFound();
        }
        lockAccounts(principal, target, false);
        lockMemberships(principal, target, factoryId);
        requireAdmin(principal, factoryId);
        var previous = repository.findMember(factoryId, target).orElseThrow(ApiException::notFound);
        if (previous.version() != version) {
            throw ApiException.conflict("MEMBERSHIP_VERSION_CONFLICT", "成员权限已变化，请刷新后再试。");
        }
        if (active) {
            validateRoles(previous.subjectType(), roles);
        } else if (!roles.isEmpty()) {
            throw ApiException.invalid("撤销授权时角色列表必须为空。");
        }
        if (previous.active() == active && previous.roles().equals(roles)) {
            return previous;
        }
        repository.changeMembership(factoryId, previous, roles, active);
        var changed = repository.findMember(factoryId, target).orElseThrow();
        audit(factoryId, principal, active ? "MEMBER_ROLES_CHANGED" : "MEMBER_REVOKED", previous, changed, requestId);
        return changed;
    }

    private Account requireAccount(UUID id, boolean lock) {
        return repository.findAccount(id, lock).filter(Account::active).orElseThrow(ApiException::unauthorized);
    }

    private FactoryAccess access(UUID principal, UUID factoryId) {
        return repository.factoryAccess(factoryId, principal).orElseThrow(ApiException::notFound);
    }

    private FactoryAccess requireAdmin(UUID principal, UUID factoryId) {
        var factory=access(principal,factoryId);
        if (!factory.roles().contains(Role.IDENTITY_ADMIN)) {
            throw ApiException.forbidden();
        }
        return factory;
    }

    private void lockAccounts(UUID actor, UUID target, boolean enrollment) {
        for (UUID account : List.of(actor, target).stream().distinct().sorted().toList()) {
            if (account.equals(actor)) {
                requireAccount(actor, true);
            } else if (enrollment) {
                // The target membership may not have a row yet.
                repository.lockForEnrollment(account);
            } else if (repository.findAccount(account, true).isEmpty()) {
                throw ApiException.notFound();
            }
        }
    }

    private void lockMemberships(UUID actor, UUID target, UUID factoryId) {
        for (UUID account : List.of(actor, target).stream().distinct().sorted().toList()) {
            repository.lockMember(factoryId, account, account.equals(target));
        }
    }

    private static void validateRoles(SubjectType type, Set<Role> roles) {
        if (roles.isEmpty() || roles.stream().anyMatch(role -> (role == Role.SUPPLIER) != (type == SubjectType.SUPPLIER))) {
            throw ApiException.invalid("请选择与账号主体匹配的角色。");
        }
    }

    private void audit(UUID factoryId, UUID actor, String action, Membership before, Membership after, UUID requestId) {
        var summary = Map.of(
                "beforeRoles", before == null ? Set.of() : before.roles(),
                "afterRoles", after.roles(),
                "active", after.active());
        repository.audit(factoryId, actor, action, after.id(), after.version(), requestId,
                json.writeValueAsString(summary));
    }
}
