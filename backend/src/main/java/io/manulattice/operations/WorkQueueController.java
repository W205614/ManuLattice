package io.manulattice.operations;

import static io.manulattice.identity.IdentityTypes.Role.*;

import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.identity.FactoryAuthorization.Scope;
import io.manulattice.http.ApiException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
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
        var scope=scope(factory,actor);
        return new Queue(preview(scope,Category.production),preview(scope,Category.deliveries),
                preview(scope,Category.incoming),preview(scope,Category.downtime),preview(scope,Category.recalls),
                preview(scope,Category.receiving),preview(scope,Category.finalInspection),preview(scope,Category.shipping),
                preview(scope,Category.processInspection),preview(scope,Category.purchaseApproval),
                preview(scope,Category.countApproval),preview(scope,Category.maintenance));
    }

    @GetMapping("/api/v1/factories/{factory}/work-queue/{category}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page page(@PathVariable UUID factory,@AuthenticationPrincipal(expression="username") String actor,
                     @PathVariable Category category,@RequestParam(defaultValue="0") @Min(0) int offset,
                     @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        var scope=scope(factory,actor);
        if(!allowed(scope,category)) throw ApiException.forbidden();
        var rows=rows(scope,category,offset,size+1);
        long total=rows.isEmpty() && offset>0 ? total(rows(scope,category,0,1)) : total(rows);
        return new Page(total,rows.size()>size,rows.subList(0,Math.min(rows.size(),size)));
    }

    private Scope scope(UUID factory,String actor) {
        return access.require(factory,UUID.fromString(actor),false,PLANNER,OPERATOR,SALES,WAREHOUSE,QUALITY_INSPECTOR,QUALITY_APPROVER,
                PURCHASE_APPROVER,INVENTORY_APPROVER,MAINTENANCE);
    }

    private List<Map<String,Object>> preview(Scope scope,Category category) {
        return allowed(scope,category)?rows(scope,category,0,8):List.of();
    }

    private static boolean allowed(Scope scope,Category category) {
        var roles=scope.roles();
        return switch(category) {
            case purchaseApproval -> roles.contains(PURCHASE_APPROVER);
            case countApproval -> roles.contains(INVENTORY_APPROVER);
            case maintenance -> roles.contains(MAINTENANCE);
            case production -> roles.contains(PLANNER) || roles.contains(OPERATOR);
            case deliveries -> roles.contains(PLANNER) || roles.contains(SALES) || roles.contains(WAREHOUSE);
            case receiving, shipping -> roles.contains(WAREHOUSE);
            case incoming, finalInspection, processInspection -> roles.contains(QUALITY_INSPECTOR) || roles.contains(QUALITY_APPROVER);
            case downtime -> roles.contains(PLANNER);
            case recalls -> roles.stream().anyMatch(role->role==QUALITY_INSPECTOR || role==QUALITY_APPROVER || role==WAREHOUSE || role==OPERATOR || role==SALES);
        };
    }

    private List<Map<String,Object>> rows(Scope scope,Category category,int offset,int size) {
        var factory=scope.factory();
        var roles=scope.roles();
        return switch(category) {
            case purchaseApproval -> jdbc.queryForList("""
                    SELECT a.id,a.number,s.name AS supplier,count(*) OVER() AS total
                    FROM purchase_application a JOIN supplier s ON (a.factory_id,a.supplier_id)=(s.factory_id,s.id)
                    WHERE a.factory_id=? AND a.state='PENDING' AND a.submitted_by<>?
                    ORDER BY a.number,a.id LIMIT ? OFFSET ?
                    """,factory,scope.actor(),size,offset);
            case countApproval -> jdbc.queryForList("""
                    SELECT c.id,c.number,l.number AS "lotNumber",count(*) OVER() AS total
                    FROM stock_count c JOIN stock_lot l ON (c.factory_id,c.lot_id)=(l.factory_id,l.id)
                    WHERE c.factory_id=? AND c.state='PENDING' AND c.submitted_by<>?
                    ORDER BY c.number,c.id LIMIT ? OFFSET ?
                    """,factory,scope.actor(),size,offset);
            case maintenance -> jdbc.queryForList("""
                    SELECT t.id,t.state,t.description,d.code,t.due_date::text AS "dueDate",count(*) OVER() AS total
                    FROM maintenance_task t JOIN device d ON (t.factory_id,t.device_id)=(d.factory_id,d.id)
                    WHERE t.factory_id=? AND (t.state='OPEN' OR (t.state='IN_PROGRESS' AND t.assignee=?))
                    ORDER BY (t.kind='REPAIR') DESC,t.due_date,t.id LIMIT ? OFFSET ?
                    """,factory,scope.actor(),size,offset);
            case production -> production(factory,roles.contains(PLANNER),offset,size);
            case deliveries -> deliveries(factory,offset,size);
            case receiving -> receiving(factory,offset,size);
            case shipping -> shipping(factory,offset,size);
            case incoming -> incoming(factory,scope.actor(),roles.contains(QUALITY_INSPECTOR),roles.contains(QUALITY_APPROVER),offset,size);
            case finalInspection -> finalInspection(factory,scope.actor(),roles.contains(QUALITY_INSPECTOR),roles.contains(QUALITY_APPROVER),offset,size);
            case processInspection -> processInspection(factory,scope.actor(),roles.contains(QUALITY_INSPECTOR),roles.contains(QUALITY_APPROVER),offset,size);
            case downtime -> downtime(factory,offset,size);
            case recalls -> recalls(factory,scope.actor(),roles.contains(QUALITY_INSPECTOR) || roles.contains(QUALITY_APPROVER),roles.contains(QUALITY_APPROVER),offset,size);
        };
    }

    private static long total(List<Map<String,Object>> rows) {
        return rows.isEmpty()?0:BusinessData.number(rows.getFirst(),"total");
    }

    private List<Map<String, Object>> production(UUID factory, boolean planner,int offset,int size) {
        return jdbc.queryForList("""
                WITH clock AS (
                    SELECT (transaction_timestamp() AT TIME ZONE time_zone)::date AS today,time_zone
                    FROM factory WHERE id=?
                ), work AS (
                    SELECT e.id,e.number,e.work_order_id AS "workId",o.name AS operation,
                        CASE WHEN gate.operation_id IS NULL THEN b.starts_at END AS "startsAt",
                        CASE WHEN step.state='RUNNING' THEN 'REPORT'
                             WHEN gate.rejected THEN 'PROCESS_INSPECTION_FAILED'
                             WHEN gate.operation_id IS NOT NULL THEN 'WAIT_PROCESS_INSPECTION'
                             WHEN step.id IS NULL THEN 'FINISH'
                             WHEN b.id IS NULL THEN 'SCHEDULE'
                             WHEN b.ends_at<=transaction_timestamp() THEN 'MISSED'
                             ELSE 'BOOKED' END AS status
                    FROM execution_batch e CROSS JOIN clock
                    LEFT JOIN LATERAL (
                        SELECT id,state,operation_id,position FROM execution_step s
                        WHERE (s.factory_id,s.execution_id)=(e.factory_id,e.id) AND s.state<>'DONE'
                        ORDER BY s.position LIMIT 1
                    ) step ON true
                    LEFT JOIN LATERAL (
                        SELECT previous.operation_id, q.state='APPROVED' AND q.passed=false AS rejected
                        FROM execution_step previous
                        LEFT JOIN process_inspection q ON (q.factory_id,q.step_id)=(previous.factory_id,previous.id)
                        WHERE (previous.factory_id,previous.execution_id)=(e.factory_id,e.id)
                            AND previous.state='DONE' AND previous.process_spec_id IS NOT NULL AND previous.good>0
                            AND (step.id IS NULL OR previous.position=step.position-1)
                            AND (q.state='APPROVED' AND q.passed) IS NOT TRUE
                        ORDER BY previous.position LIMIT 1
                    ) gate ON true
                    LEFT JOIN operation_definition o ON o.factory_id=e.factory_id AND o.id=coalesce(gate.operation_id,step.operation_id)
                    LEFT JOIN device_booking b ON (b.factory_id,b.step_id)=(e.factory_id,step.id) AND b.active
                    WHERE e.factory_id=? AND e.state IN ('PLANNED','RUNNING')
                        AND (step.id IS NOT NULL OR e.state='RUNNING')
                        AND (? OR gate.operation_id IS NOT NULL OR step.id IS NULL OR step.state='RUNNING'
                            OR ((b.starts_at AT TIME ZONE clock.time_zone)::date<=clock.today AND b.ends_at>transaction_timestamp()))
                ) SELECT *,count(*) OVER() AS total FROM work
                  ORDER BY CASE status WHEN 'PROCESS_INSPECTION_FAILED' THEN 0 WHEN 'MISSED' THEN 1 WHEN 'REPORT' THEN 2
                              WHEN 'FINISH' THEN 3 WHEN 'WAIT_PROCESS_INSPECTION' THEN 4 WHEN 'SCHEDULE' THEN 5 ELSE 6 END,
                           "startsAt",number,id LIMIT ? OFFSET ?
                """, factory, factory, planner,size,offset);
    }

    private List<Map<String, Object>> deliveries(UUID factory,int offset,int size) {
        return jdbc.queryForList("""
                SELECT s.id,s.number,c.name AS customer,s.due_date::text AS "dueDate",
                       s.due_date<clock.today AS overdue,s.due_date>clock.today AS upcoming,count(*) OVER() AS total
                FROM sales_order s JOIN factory f ON f.id=s.factory_id
                JOIN customer c ON (c.factory_id,c.id)=(s.factory_id,s.customer_id)
                CROSS JOIN LATERAL (SELECT (transaction_timestamp() AT TIME ZONE f.time_zone)::date AS today) clock
                WHERE s.factory_id=? AND s.state IN ('CONFIRMED','PARTIAL')
                  AND s.due_date<=clock.today+7
                  AND EXISTS (
                    SELECT 1 FROM sales_line l LEFT JOIN work_order w ON (w.factory_id,w.sales_line_id)=(l.factory_id,l.id)
                    WHERE (l.factory_id,l.order_id)=(s.factory_id,s.id) AND l.shipped<l.quantity AND l.close_reason IS NULL
                      AND (s.due_date<=clock.today OR w.id IS NULL OR w.allocated<w.target OR EXISTS (
                        SELECT 1 FROM execution_batch e JOIN execution_step step
                          ON (step.factory_id,step.execution_id)=(e.factory_id,e.id)
                        LEFT JOIN device_booking b ON (b.factory_id,b.step_id)=(step.factory_id,step.id) AND b.active
                        WHERE (e.factory_id,e.work_order_id)=(w.factory_id,w.id) AND e.state IN ('PLANNED','RUNNING')
                          AND step.state<>'DONE' AND (b.id IS NULL OR (b.ends_at AT TIME ZONE f.time_zone)::date>s.due_date
                            OR EXISTS (SELECT 1 FROM device_downtime d WHERE (d.factory_id,d.device_id)=(b.factory_id,b.device_id)
                              AND d.starts_at<b.ends_at AND (d.ends_at IS NULL OR d.ends_at>b.starts_at)))
                      ))
                  ) ORDER BY s.due_date,s.number,s.id LIMIT ? OFFSET ?
                """, factory,size,offset);
    }

    private List<Map<String, Object>> incoming(UUID factory, UUID actor, boolean inspect, boolean approve,int offset,int size) {
        return jdbc.queryForList("""
                SELECT i.id,i.number,i.state,l.number AS "lotNumber",m.code AS "materialCode",count(*) OVER() AS total
                FROM incoming_inspection i JOIN stock_lot l ON (l.factory_id,l.id)=(i.factory_id,i.lot_id)
                JOIN material m ON (m.factory_id,m.id)=(l.factory_id,l.material_id)
                WHERE i.factory_id=? AND ((? AND i.state='DRAFT') OR (? AND i.state='PENDING' AND i.submitted_by<>?))
                ORDER BY (i.state='PENDING') DESC,i.number,i.id LIMIT ? OFFSET ?
                """, factory, inspect, approve, actor,size,offset);
    }

    private List<Map<String, Object>> processInspection(UUID factory, UUID actor, boolean inspect, boolean approve,int offset,int size) {
        return jdbc.queryForList("""
                SELECT q.id,q.state,e.number AS "executionNumber",o.name AS operation,count(*) OVER() AS total
                FROM process_inspection q JOIN execution_step s ON (q.factory_id,q.step_id)=(s.factory_id,s.id)
                JOIN execution_batch e ON (s.factory_id,s.execution_id)=(e.factory_id,e.id)
                JOIN operation_definition o ON (s.factory_id,s.operation_id)=(o.factory_id,o.id)
                WHERE q.factory_id=? AND e.state='RUNNING'
                    AND ((? AND q.state='DRAFT') OR (? AND q.state='PENDING' AND q.submitted_by<>?))
                ORDER BY (q.state='DRAFT'),e.number,s.position,q.id LIMIT ? OFFSET ?
                """,factory,inspect,approve,actor,size,offset);
    }

    private List<Map<String, Object>> finalInspection(UUID factory, UUID actor, boolean inspect, boolean approve,int offset,int size) {
        return jdbc.queryForList("""
                SELECT i.id,i.number,i.state,l.number AS "lotNumber",e.number AS "executionNumber",count(*) OVER() AS total
                FROM final_inspection i JOIN stock_lot l ON (i.factory_id,i.lot_id)=(l.factory_id,l.id)
                JOIN execution_batch e ON (e.factory_id,e.id)=(l.factory_id,l.execution_id)
                WHERE i.factory_id=? AND (
                    (? AND i.state='DRAFT')
                    OR (? AND ((i.state='PENDING' AND i.submitted_by<>?) OR (i.state='SCRAP_PENDING' AND i.scrap_requested_by<>?)))
                )
                ORDER BY (i.state='DRAFT'),i.number,i.id LIMIT ? OFFSET ?
                """,factory,inspect,approve,actor,actor,size,offset);
    }

    private List<Map<String, Object>> downtime(UUID factory,int offset,int size) {
        return jdbc.queryForList("""
                SELECT d.id,d.kind,d.starts_at AS "startsAt",d.task_id AS "taskId",a.code,a.name,count(*) OVER() AS total
                FROM device_downtime d JOIN device a ON (a.factory_id,a.id)=(d.factory_id,d.device_id)
                WHERE d.factory_id=? AND d.starts_at<=transaction_timestamp()
                  AND (d.ends_at IS NULL OR d.ends_at>transaction_timestamp())
                ORDER BY (d.kind='ACTUAL') DESC,d.starts_at,d.id LIMIT ? OFFSET ?
                """, factory,size,offset);
    }

    private List<Map<String,Object>> recalls(UUID factory,UUID actor,boolean quality,boolean approver,int offset,int size) {
        return jdbc.queryForList("""
                SELECT c.id,c.number,c.state,l.number AS "lotNumber",pending.items AS "pendingItems",count(*) OVER() AS total
                FROM quality_recall c JOIN stock_lot l ON (l.factory_id,l.id)=(c.factory_id,c.source_lot_id)
                CROSS JOIN LATERAL (SELECT count(*) AS items FROM quality_recall_item i
                    WHERE (i.factory_id,i.recall_id)=(c.factory_id,c.id) AND i.completed_at IS NULL AND (? OR i.owner_id=?)) pending
                WHERE c.factory_id=? AND ((c.state='OPEN' AND (? OR pending.items>0))
                    OR (c.state='PENDING' AND ? AND c.opened_by<>? AND c.submitted_by<>?))
                ORDER BY (c.state='PENDING') DESC,c.opened_at,c.id LIMIT ? OFFSET ?
                """,quality,actor,factory,quality,approver,actor,actor,size,offset);
    }

    private List<Map<String,Object>> receiving(UUID factory,int offset,int size) {
        return jdbc.queryForList("""
                SELECT p.id,p.number,p.state,s.name AS supplier,balance.remaining,count(*) OVER() AS total
                FROM purchase_order p JOIN supplier s ON (p.factory_id,p.supplier_id)=(s.factory_id,s.id)
                JOIN LATERAL (
                    SELECT string_agg(q.quantity::text || ' ' || q.unit,'、' ORDER BY q.unit) AS remaining
                    FROM (
                        SELECT m.unit,sum(l.quantity-l.received) AS quantity
                        FROM purchase_order_line l JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
                        WHERE l.factory_id=p.factory_id AND l.order_id=p.id AND l.received<l.quantity
                        GROUP BY m.unit
                    ) q
                ) balance ON balance.remaining IS NOT NULL
                WHERE p.factory_id=? AND p.state IN ('SENT','PARTIAL')
                ORDER BY p.sent_at,p.id LIMIT ? OFFSET ?
                """,factory,size,offset);
    }

    private List<Map<String,Object>> shipping(UUID factory,int offset,int size) {
        return jdbc.queryForList("""
                SELECT s.id,s.number,c.name AS customer,s.due_date AS "dueDate",count(*) OVER() AS total
                FROM sales_order s JOIN customer c ON (s.factory_id,s.customer_id)=(c.factory_id,c.id)
                WHERE s.factory_id=? AND EXISTS (
                    SELECT 1 FROM sales_line l
                    JOIN work_order w ON (l.factory_id,l.id)=(w.factory_id,w.sales_line_id)
                    JOIN execution_batch e ON (w.factory_id,w.id)=(e.factory_id,e.work_order_id)
                    JOIN stock_lot lot ON (e.factory_id,e.id)=(lot.factory_id,lot.execution_id)
                    JOIN stock_balance b ON (lot.factory_id,lot.id)=(b.factory_id,b.lot_id)
                    WHERE (l.factory_id,l.order_id)=(s.factory_id,s.id)
                        AND l.bom_id IS NOT NULL AND l.shipped<l.quantity AND l.close_reason IS NULL
                        AND lot.state='RELEASED' AND b.on_hand>b.reserved
                )
                ORDER BY s.due_date,s.number,s.id LIMIT ? OFFSET ?
                """,factory,size,offset);
    }

    enum Category { production, deliveries, incoming, downtime, recalls, receiving, finalInspection, shipping, processInspection, purchaseApproval, countApproval, maintenance }
    record Page(long total,boolean hasMore,List<Map<String,Object>> items) {}
    record Queue(List<Map<String, Object>> production, List<Map<String, Object>> deliveries,
                 List<Map<String, Object>> incoming, List<Map<String, Object>> downtime,List<Map<String,Object>> recalls,
                 List<Map<String,Object>> receiving, List<Map<String,Object>> finalInspection, List<Map<String,Object>> shipping,
                 List<Map<String,Object>> processInspection,List<Map<String,Object>> purchaseApproval,
                 List<Map<String,Object>> countApproval,List<Map<String,Object>> maintenance) {}
}
