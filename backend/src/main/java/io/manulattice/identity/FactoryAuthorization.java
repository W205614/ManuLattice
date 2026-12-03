package io.manulattice.identity;

import static io.manulattice.identity.IdentityTypes.Role;

import io.manulattice.http.ApiException;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FactoryAuthorization {
    private final IdentityRepository identity;

    FactoryAuthorization(IdentityRepository identity) {
        this.identity = identity;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Scope require(UUID factory, UUID actor, boolean writing, Role... roles) {
        identity.findAccount(actor, writing).filter(IdentityTypes.Account::active).orElseThrow(ApiException::unauthorized);
        if (writing) identity.lockMember(factory, actor, false);
        var member = identity.findMember(factory, actor).filter(IdentityTypes.Membership::active)
                .orElseThrow(ApiException::notFound);
        if (Collections.disjoint(member.roles(), List.of(roles))) throw ApiException.forbidden();
        return new Scope(factory, actor, member.supplierId(), Set.copyOf(member.roles()));
    }

    public record Scope(UUID factory, UUID actor, UUID supplier, Set<Role> roles) {}
}
