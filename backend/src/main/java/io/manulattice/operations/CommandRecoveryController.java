package io.manulattice.operations;

import static io.manulattice.identity.IdentityTypes.Role.OPERATOR;
import static io.manulattice.identity.IdentityTypes.Role.WAREHOUSE;

import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.identity.IdentityTypes.Role;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate jdbc;

    CommandRecoveryController(FactoryAuthorization access, BusinessCommands commands, JdbcTemplate jdbc) {
        this.access = access;
        this.commands = commands;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/factories/{factory}/command-receipts/{kind}/{key}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Recovery receipt(@PathVariable UUID factory, @AuthenticationPrincipal(expression = "username") String actor,
                            @PathVariable Kind kind, @PathVariable UUID key) {
        var scope = access.require(factory, UUID.fromString(actor), false, kind.role);
        var receipt = commands.receipt(scope, kind.command, key).orElse(null);
        var target = receipt == null ? null : jdbc.queryForObject(kind.targetQuery, (row, index) -> new Target(
                row.getObject("document_id", UUID.class), row.getString("number"),
                row.getObject("subject_id", UUID.class)), factory, receipt.id());
        return new Recovery(receipt, target);
    }

    enum Kind {
        receiving("receive-purchase-order", WAREHOUSE, """
                SELECT p.id AS document_id,p.number,p.id AS subject_id
                FROM goods_receipt r JOIN purchase_order p ON (r.factory_id,r.order_id)=(p.factory_id,p.id)
                WHERE r.factory_id=? AND r.id=?
                """),
        issue("issue-execution-material", WAREHOUSE, """
                SELECT e.id AS document_id,e.number,i.reservation_id AS subject_id
                FROM material_issue i JOIN execution_batch e ON (i.factory_id,i.execution_id)=(e.factory_id,e.id)
                WHERE i.factory_id=? AND i.id=?
                """),
        report("report-production-step", OPERATOR, """
                SELECT e.id AS document_id,e.number,s.id AS subject_id
                FROM execution_step s JOIN execution_batch e ON (s.factory_id,s.execution_id)=(e.factory_id,e.id)
                WHERE s.factory_id=? AND s.id=?
                """),
        shipment("ship-sales-line", WAREHOUSE, """
                SELECT o.id AS document_id,o.number,l.id AS subject_id
                FROM shipment s JOIN sales_line l ON (s.factory_id,s.order_line_id)=(l.factory_id,l.id)
                JOIN sales_order o ON (l.factory_id,l.order_id)=(o.factory_id,o.id)
                WHERE s.factory_id=? AND s.id=?
                """);

        final String command;
        final Role role;
        final String targetQuery;

        Kind(String command, Role role, String targetQuery) {
            this.command = command;
            this.role = role;
            this.targetQuery = targetQuery;
        }
    }

    record Target(UUID documentId, String documentNumber, UUID subjectId) {}
    record Recovery(BusinessCommands.Receipt receipt, Target target) {}
}
