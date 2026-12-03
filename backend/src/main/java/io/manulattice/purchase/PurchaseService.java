package io.manulattice.purchase;

import static io.manulattice.identity.IdentityTypes.Role.*;
import static io.manulattice.operations.BusinessData.*;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.operations.BusinessCommands;
import io.manulattice.operations.BusinessCommands.Receipt;
import io.manulattice.operations.BusinessData;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PurchaseService {
    private static final String APP_VIEW = """
            SELECT a.id, a.number, a.supplier_id AS "supplierId", s.name AS "supplierName", a.currency,
                   a.reason, a.state, a.version, a.demand_line_id AS "demandLineId",a.demand_bom_id AS "demandBomId",
                   a.submitted_by AS "submittedBy", a.decision_reason AS "decisionReason"
            FROM purchase_application a JOIN supplier s ON (a.factory_id,a.supplier_id)=(s.factory_id,s.id)
            WHERE a.factory_id=? AND (? OR a.state <> 'DRAFT')
            """;
    private static final String ORDER_VIEW = """
            SELECT p.id, p.number, s.name AS "supplierName", p.currency, p.state, p.version, p.closed_reason AS "closedReason"
            FROM purchase_order p JOIN supplier s ON (p.factory_id,p.supplier_id)=(s.factory_id,s.id)
            WHERE p.factory_id=? AND (?::uuid IS NULL OR (p.supplier_id=? AND p.sent_at IS NOT NULL))
            """;
    private final JdbcTemplate jdbc;
    private final FactoryAuthorization access;
    private final BusinessData data;
    private final BusinessCommands commands;

    PurchaseService(JdbcTemplate jdbc, FactoryAuthorization access, BusinessData data, BusinessCommands commands) {
        this.jdbc = jdbc; this.access = access; this.data = data; this.commands = commands;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String,Object>> applications(UUID factory, UUID actor, boolean pendingOnly, int offset, int size) {
        var scope = access.require(factory, actor, false, PURCHASER, PURCHASE_APPROVER);
        return jdbc.queryForList(APP_VIEW + " AND (NOT ? OR a.state='PENDING') ORDER BY a.number DESC,a.id LIMIT ? OFFSET ?",
                factory, scope.roles().contains(PURCHASER), pendingOnly, size, offset);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> application(UUID factory, UUID actor, UUID application) {
        var scope = access.require(factory, actor, false, PURCHASER, PURCHASE_APPROVER);
        var header = data.require(APP_VIEW + " AND a.id=?", factory, scope.roles().contains(PURCHASER), application);
        header.put("lines", jdbc.queryForList("""
                SELECT l.id, l.material_id AS "materialId", m.code AS "materialCode", l.quantity::text,
                       l.unit_price::text AS "unitPrice",l.demand_quantity::text AS "demandQuantity"
                FROM purchase_application_line l JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
                WHERE l.factory_id=? AND l.application_id=? ORDER BY l.position
                """, factory, application));
        return header;
    }

    @Transactional
    public Receipt save(UUID factory, UUID actor, UUID application, long expected, PurchaseController.Application input, UUID request) {
        var scope = access.require(factory, actor, true, PURCHASER);
        data.require("SELECT id FROM supplier WHERE factory_id=? AND id=?", factory, input.supplierId());
        var demand = input.demandLineId() == null ? Map.<String,Object>of() : data.require("""
                SELECT bom_id,quantity,demand_at FROM sales_line
                WHERE factory_id=? AND id=? AND bom_id IS NOT NULL AND close_reason IS NULL
                """, factory, input.demandLineId());
        UUID id = application == null ? UUID.randomUUID() : application;
        if (application == null) {
            jdbc.update("""
                    INSERT INTO purchase_application(factory_id,id,supplier_id,currency,reason,demand_line_id,demand_bom_id,demand_calculated_at)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, factory, id, input.supplierId(), input.currency(), input.reason().trim(), input.demandLineId(),
                    demand.get("bom_id"), demand.get("demand_at"));
        } else {
            var previous = lockApplication(factory, id);
            version(previous, expected);
            state(previous, "DRAFT");
            jdbc.update("""
                    UPDATE purchase_application SET supplier_id=?, currency=?, reason=?, demand_line_id=?,demand_bom_id=?,
                        demand_calculated_at=?, version=version+1
                    WHERE factory_id=? AND id=?
                    """, input.supplierId(), input.currency(), input.reason().trim(), input.demandLineId(),
                    demand.get("bom_id"), demand.get("demand_at"), factory, id);
            jdbc.update("DELETE FROM purchase_application_line WHERE factory_id=? AND application_id=?", factory, id);
        }
        int position = 0;
        for (var item : input.lines()) {
            data.require("SELECT id FROM material WHERE factory_id=? AND id=?", factory, item.materialId());
            Long requirement = null;
            if (!demand.isEmpty()) {
                long units = number(data.require("""
                        SELECT units FROM bom_component WHERE factory_id=? AND bom_id=? AND material_id=?
                        """,factory,demand.get("bom_id"),item.materialId()),"units");
                try { requirement = Math.multiplyExact(number(demand,"quantity"),units); }
                catch (ArithmeticException error) { throw ApiException.invalid("订单物料需求超出支持范围。"); }
            }
            jdbc.update("""
                    INSERT INTO purchase_application_line(factory_id,id,application_id,material_id,quantity,unit_price,position,demand_quantity)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, factory, UUID.randomUUID(), id, item.materialId(), quantity(item.quantity(), false),
                    price(item.unitPrice()), ++position, requirement);
        }
        return commands.audit(scope, application == null ? "PURCHASE_APPLICATION_CREATED" : "PURCHASE_APPLICATION_EDITED",
                id, expected + 1, request, Map.of("supplierId", input.supplierId(), "lines", position));
    }

    @Transactional
    public Receipt applicationAction(UUID factory, UUID actor, UUID id, String action, UUID key,
                                     PurchaseController.Decision input, UUID request) {
        boolean approval = action.equals("approve") || action.equals("return");
        var scope = access.require(factory, actor, true, approval ? PURCHASE_APPROVER : PURCHASER);
        String reason = action.equals("return") ? requireReason(input.reason()) : "";
        return commands.once(scope, "purchase-application-" + action, key, List.of(id, input.version(), reason), () -> {
            var previous = lockApplication(factory, id);
            version(previous, input.version());
            if (action.equals("order")) {
                state(previous, "APPROVED");
                var order = UUID.randomUUID();
                if (jdbc.update("""
                        INSERT INTO purchase_order(factory_id,id,application_id,supplier_id,currency)
                        VALUES (?,?,?,?,?) ON CONFLICT (factory_id,application_id) DO NOTHING
                        """, factory, order, id, previous.get("supplier_id"), previous.get("currency")) == 0) {
                    throw ApiException.conflict("ORDER_ALREADY_CREATED", "该批准申请已生成采购单。");
                }
                var lines = jdbc.queryForList("""
                        SELECT material_id,quantity,unit_price FROM purchase_application_line
                        WHERE factory_id=? AND application_id=? ORDER BY position
                        """, factory, id);
                for (var line : lines) {
                    jdbc.update("""
                            INSERT INTO purchase_order_line(factory_id,id,order_id,material_id,quantity,unit_price)
                            VALUES (?,?,?,?,?,?)
                            """, factory, UUID.randomUUID(), order, line.get("material_id"), line.get("quantity"), line.get("unit_price"));
                }
                return commands.audit(scope, "PURCHASE_ORDER_CREATED", order, 1, request, Map.of("applicationId", id));
            }
            if (approval) {
                state(previous, "PENDING");
                otherActor(actor, previous.get("submitted_by"));
            } else {
                state(previous, "DRAFT");
            }
            String next = switch (action) {
                case "submit" -> "PENDING";
                case "approve" -> "APPROVED";
                case "return" -> "DRAFT";
                default -> throw new IllegalArgumentException("Unsupported purchase application command");
            };
            jdbc.update("""
                    UPDATE purchase_application SET state=?, version=version+1, submitted_by=?, decided_by=?, decision_reason=?
                    WHERE factory_id=? AND id=?
                    """, next, approval ? previous.get("submitted_by") : actor, approval ? actor : null,
                    reason.isEmpty() ? null : reason, factory, id);
            return commands.audit(scope, "PURCHASE_APPLICATION_" + action.toUpperCase(Locale.ROOT),
                    id, input.version()+1, request, Map.of("state", next, "reason", reason));
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String,Object>> orders(UUID factory, UUID actor, int offset, int size) {
        var scope = access.require(factory, actor, false, PURCHASER, WAREHOUSE, SUPPLIER);
        return jdbc.queryForList(ORDER_VIEW + " ORDER BY p.number DESC,p.id LIMIT ? OFFSET ?",
                factory, scope.supplier(), scope.supplier(), size, offset);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> order(UUID factory, UUID actor, UUID id) {
        var scope = access.require(factory, actor, false, PURCHASER, WAREHOUSE, SUPPLIER);
        var header = data.require(ORDER_VIEW + " AND p.id=?", factory, scope.supplier(), scope.supplier(), id);
        header.put("lines", jdbc.queryForList("""
                SELECT l.id, l.material_id AS "materialId", m.code AS "materialCode", l.quantity::text, l.received::text,
                       (l.quantity-l.received)::text AS remaining, l.unit_price::text AS "unitPrice"
                FROM purchase_order_line l JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
                WHERE l.factory_id=? AND l.order_id=? ORDER BY m.code,l.id
                """, factory, id));
        if (scope.supplier() == null) {
            header.put("receipts", jdbc.queryForList("""
                    SELECT id,number,version,reversal_reason AS "reversalReason",recorded_at AS "recordedAt"
                    FROM goods_receipt WHERE factory_id=? AND order_id=? ORDER BY recorded_at,id
                    """, factory, id));
        }
        return header;
    }

    @Transactional
    public Receipt orderAction(UUID factory, UUID actor, UUID id, String action, UUID key,
                               PurchaseController.Decision input, UUID request) {
        var scope = access.require(factory, actor, true, PURCHASER);
        String reason = action.equals("close") ? requireReason(input.reason()) : "";
        return commands.once(scope, "purchase-order-" + action, key, List.of(id, input.version(), reason), () -> {
            var previous = lockOrder(factory, id);
            version(previous, input.version());
            if (action.equals("send")) {
                state(previous, "DRAFT");
                jdbc.update("""
                        UPDATE purchase_order SET state='SENT', sent_at=statement_timestamp(),version=version+1 WHERE factory_id=? AND id=?
                        """, factory, id);
            } else {
                requireOpen(previous);
                jdbc.update("""
                        UPDATE purchase_order SET state='CLOSED',closed_reason=?,version=version+1 WHERE factory_id=? AND id=?
                        """, reason, factory, id);
            }
            return commands.audit(scope, "PURCHASE_ORDER_" + action.toUpperCase(Locale.ROOT), id, input.version()+1, request,
                    Map.of("reason", reason));
        });
    }

    Map<String,Object> lockOrder(UUID factory, UUID id) {
        return data.require("SELECT * FROM purchase_order WHERE factory_id=? AND id=? FOR UPDATE", factory, id);
    }

    static void requireOpen(Map<String,Object> order) {
        if (!List.of("SENT", "PARTIAL").contains(order.get("state"))) {
            throw ApiException.conflict("ORDER_NOT_OPEN", "采购单当前不可收货或关闭。");
        }
    }

    static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) throw ApiException.invalid("请输入原因。");
        return reason.trim();
    }

    private Map<String,Object> lockApplication(UUID factory, UUID id) {
        return data.require("SELECT * FROM purchase_application WHERE factory_id=? AND id=? FOR UPDATE", factory, id);
    }
}
