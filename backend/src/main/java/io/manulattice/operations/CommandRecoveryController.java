package io.manulattice.operations;

import static io.manulattice.identity.IdentityTypes.Role.OPERATOR;
import static io.manulattice.identity.IdentityTypes.Role.WAREHOUSE;

import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.identity.IdentityTypes.Role;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CommandRecoveryController {
    private final FactoryAuthorization access;
    private final BusinessCommands commands;

    CommandRecoveryController(FactoryAuthorization access, BusinessCommands commands) {
        this.access = access;
        this.commands = commands;
    }

    @GetMapping("/api/v1/factories/{factory}/command-receipts/{kind}/{key}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Recovery receipt(@PathVariable UUID factory, @AuthenticationPrincipal(expression = "username") String actor,
                            @PathVariable Kind kind, @PathVariable UUID key) {
        var scope = access.require(factory, UUID.fromString(actor), false, kind.role);
        return new Recovery(commands.receipt(scope, kind.command, key).orElse(null));
    }

    enum Kind {
        receiving("receive-purchase-order", WAREHOUSE), issue("issue-execution-material", WAREHOUSE),
        report("report-production-step", OPERATOR), shipment("ship-sales-line", WAREHOUSE);

        final String command;
        final Role role;

        Kind(String command, Role role) {
            this.command = command;
            this.role = role;
        }
    }

    record Recovery(BusinessCommands.Receipt receipt) {}
}
