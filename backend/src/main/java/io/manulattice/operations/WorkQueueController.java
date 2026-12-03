package io.manulattice.operations;

import static io.manulattice.identity.IdentityTypes.Role.*;

import io.manulattice.identity.FactoryAuthorization;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WorkQueueController {
    private final JdbcTemplate jdbc;
    private final FactoryAuthorization access;

    WorkQueueController(JdbcTemplate jdbc, FactoryAuthorization access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping("/api/v1/factories/{factory}/work-queue")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Queue queue(@PathVariable UUID factory, @AuthenticationPrincipal(expression = "username") String actor) {
        var scope = access.require(factory, UUID.fromString(actor), false, PLANNER, OPERATOR, SALES, WAREHOUSE,
                QUALITY_INSPECTOR, QUALITY_APPROVER);
        var roles = scope.roles();
        boolean planner = roles.contains(PLANNER);
        boolean operator = roles.contains(OPERATOR);
        boolean inspect = roles.contains(QUALITY_INSPECTOR);
        boolean approve = roles.contains(QUALITY_APPROVER);
        return new Queue(
                planner || operator ? production(factory, planner) : List.of(),
                planner || roles.contains(SALES) || roles.contains(WAREHOUSE) ? deliveries(factory) : List.of(),
                inspect || approve ? incoming(factory, scope.actor(), inspect, approve) : List.of(),
                planner ? downtime(factory) : List.of());
    }

    private List<Map<String, Object>> production(UUID factory, boolean planner) {
        return jdbc.queryForList("""
                WITH clock AS (
                    SELECT (transaction_timestamp() AT TIME ZONE time_zone)::date AS today,time_zone
                    FROM factory WHERE id=?
                ), work AS (
                    SELECT e.id,e.number,e.work_order_id AS "workId",o.name AS operation,b.starts_at AS "startsAt",
                        CASE WHEN step.state='RUNNING' THEN 'REPORT'
                             WHEN step.id IS NULL THEN 'FINISH'
                             WHEN b.id IS NULL THEN 'SCHEDULE'
                             WHEN b.ends_at<=transaction_timestamp() THEN 'MISSED'
                             ELSE 'BOOKED' END AS status
                    FROM execution_batch e CROSS JOIN clock
                    LEFT JOIN LATERAL (
                        SELECT id,state,operation_id FROM execution_step s
                        WHERE (s.factory_id,s.execution_id)=(e.factory_id,e.id) AND s.state<>'DONE'
                        ORDER BY s.position LIMIT 1
                    ) step ON true
                    LEFT JOIN operation_definition o ON (o.factory_id,o.id)=(e.factory_id,step.operation_id)
                    LEFT JOIN device_booking b ON (b.factory_id,b.step_id)=(e.factory_id,step.id) AND b.active
                    WHERE e.factory_id=? AND e.state IN ('PLANNED','RUNNING')
                        AND (step.id IS NOT NULL OR e.state='RUNNING')
                        AND (? OR step.id IS NULL OR step.state='RUNNING'
                            OR ((b.starts_at AT TIME ZONE clock.time_zone)::date<=clock.today AND b.ends_at>transaction_timestamp()))
                ) SELECT * FROM work
                  ORDER BY CASE status WHEN 'MISSED' THEN 0 WHEN 'REPORT' THEN 1 WHEN 'FINISH' THEN 2
                              WHEN 'SCHEDULE' THEN 3 ELSE 4 END,"startsAt",number,id LIMIT 8
                """, factory, factory, planner);
    }

    private List<Map<String, Object>> deliveries(UUID factory) {
        return jdbc.queryForList("""
                SELECT s.id,s.number,c.name AS customer,s.due_date::text AS "dueDate",
                       s.due_date<(transaction_timestamp() AT TIME ZONE f.time_zone)::date AS overdue
                FROM sales_order s JOIN factory f ON f.id=s.factory_id
                JOIN customer c ON (c.factory_id,c.id)=(s.factory_id,s.customer_id)
                WHERE s.factory_id=? AND s.state IN ('CONFIRMED','PARTIAL')
                  AND s.due_date<=(transaction_timestamp() AT TIME ZONE f.time_zone)::date
                  AND EXISTS (SELECT 1 FROM sales_line l WHERE (l.factory_id,l.order_id)=(s.factory_id,s.id)
                              AND l.shipped<l.quantity AND l.close_reason IS NULL)
                ORDER BY s.due_date,s.number,s.id LIMIT 8
                """, factory);
    }

    private List<Map<String, Object>> incoming(UUID factory, UUID actor, boolean inspect, boolean approve) {
        return jdbc.queryForList("""
                SELECT i.id,i.number,i.state,l.number AS "lotNumber",m.code AS "materialCode"
                FROM incoming_inspection i JOIN stock_lot l ON (l.factory_id,l.id)=(i.factory_id,i.lot_id)
                JOIN material m ON (m.factory_id,m.id)=(l.factory_id,l.material_id)
                WHERE i.factory_id=? AND ((? AND i.state='DRAFT') OR (? AND i.state='PENDING' AND i.submitted_by<>?))
                ORDER BY (i.state='PENDING') DESC,i.number,i.id LIMIT 8
                """, factory, inspect, approve, actor);
    }

    private List<Map<String, Object>> downtime(UUID factory) {
        return jdbc.queryForList("""
                SELECT d.id,d.kind,d.starts_at AS "startsAt",d.task_id AS "taskId",a.code,a.name
                FROM device_downtime d JOIN device a ON (a.factory_id,a.id)=(d.factory_id,d.device_id)
                WHERE d.factory_id=? AND d.starts_at<=transaction_timestamp()
                  AND (d.ends_at IS NULL OR d.ends_at>transaction_timestamp())
                ORDER BY (d.kind='ACTUAL') DESC,d.starts_at,d.id LIMIT 8
                """, factory);
    }

    record Queue(List<Map<String, Object>> production, List<Map<String, Object>> deliveries,
                 List<Map<String, Object>> incoming, List<Map<String, Object>> downtime) {}
}
