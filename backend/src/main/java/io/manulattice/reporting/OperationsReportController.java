package io.manulattice.reporting;

import static io.manulattice.identity.IdentityTypes.Role.*;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.operations.BusinessData;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}/reports")
public class OperationsReportController {
    private static final String DELIVERY="""
            SELECT l.id,l.order_id AS "orderId",o.number,o.due_date AS "dueDate",l.quantity,
              coalesce((SELECT sum(n.quantity) FROM shipment s JOIN shipment_line n ON (s.factory_id,s.id)=(n.factory_id,n.shipment_id)
                  WHERE s.factory_id=o.factory_id AND s.order_line_id=l.id AND
                  (s.shipped_at AT TIME ZONE ?)::date<=o.due_date),0) AS "shippedOnTime"
            FROM sales_order o JOIN sales_line l ON (o.factory_id,o.id)=(l.factory_id,l.order_id)
            WHERE o.factory_id=? AND o.state<>'DRAFT' AND o.due_date BETWEEN ? AND ? AND o.due_date<?
            """;
    private static final String INCOMING="""
            SELECT i.id,i.number,i.receipt_line_id AS "receiptLineId",i.approved_at AS "approvedAt",
                   i.released::text,i.quantity::text,m.code AS "materialCode",m.unit
            FROM incoming_inspection i JOIN material m ON (m.factory_id,m.id)=(i.factory_id,i.material_id)
            WHERE i.factory_id=? AND i.state='APPROVED' AND i.approved_at>=? AND i.approved_at<?
            """;
    private static final String STOCK="""
            SELECT b.lot_id AS "lotId",b.location_id AS "locationId",s.code AS "locationCode",m.code AS "materialCode",m.unit,l.number,(b.on_hand-b.reserved) AS available
            FROM stock_lot l JOIN stock_balance b ON (l.factory_id,l.id)=(b.factory_id,b.lot_id)
            JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
            JOIN stock_location s ON (s.factory_id,s.id)=(b.factory_id,b.location_id)
            WHERE l.factory_id=? AND l.state='RELEASED' AND b.on_hand>b.reserved
            """;
    private static final String DOWNTIME="""
            SELECT n.id,n.device_id AS "deviceId",d.code AS "deviceCode",n.task_id AS "taskId",n.kind,
                   greatest(n.starts_at,?::timestamptz) AS start,least(coalesce(n.ends_at,?::timestamptz),?::timestamptz) AS "end"
            FROM device_downtime n JOIN device d ON (n.factory_id,n.device_id)=(d.factory_id,d.id)
            WHERE n.factory_id=? AND n.starts_at<? AND coalesce(n.ends_at,?::timestamptz)>? AND ?::timestamptz>?::timestamptz
            """;
    private static final String COST="""
            SELECT u.id,u.execution_id AS "executionId",u.lot_id AS "lotId",u.occurred_at AS "occurredAt",
                  e.number AS "executionNumber",l.number AS "lotNumber",u.quantity::text,r.currency,
                  r.unit_price::text AS "unitPrice",(u.quantity*r.unit_price)::text AS cost
            FROM material_usage u JOIN stock_lot l ON (u.factory_id,u.lot_id)=(l.factory_id,l.id)
            JOIN execution_batch e ON (u.factory_id,u.execution_id)=(e.factory_id,e.id)
            LEFT JOIN goods_receipt_line r ON (l.factory_id,l.receipt_line_id)=(r.factory_id,r.id)
            WHERE u.factory_id=? AND u.occurred_at>=? AND u.occurred_at<?
            """;
    private final JdbcTemplate jdbc;
    private final FactoryAuthorization access;
    private final BusinessData data;

    OperationsReportController(JdbcTemplate jdbc,FactoryAuthorization access,BusinessData data) {
        this.jdbc=jdbc;this.access=access;this.data=data;
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object summary(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                          @RequestParam LocalDate from,@RequestParam LocalDate through) {
        var window=window(factory,UUID.fromString(actor),from,through);
        var delivery=query(factory,Metric.delivery,window);
        var incoming=query(factory,Metric.incoming,window);
        var stock=query(factory,Metric.stock,window);
        var downtime=query(factory,Metric.downtime,window);
        var cost=query(factory,Metric.cost,window);
        return Map.of("asOf",window.now(),"timeZone",window.zone(),
                "delivery",data.require("""
                    SELECT count(*) FILTER (WHERE "shippedOnTime">=quantity)::text AS numerator,count(*)::text AS denominator FROM (
                    """+delivery.sql()+") rows",delivery.args()),
                "incoming",jdbc.queryForList("""
                    SELECT unit,sum(released::bigint)::text AS numerator,sum(quantity::bigint)::text AS denominator FROM (
                    """+incoming.sql()+") rows GROUP BY unit ORDER BY unit",incoming.args()),
                "stock",jdbc.queryForList("""
                    SELECT "materialCode",unit,sum(available)::text AS available FROM (
                    """+stock.sql()+"""
                    ) rows GROUP BY "materialCode",unit ORDER BY "materialCode",unit
                    """,stock.args()),
                "downtime",jdbc.queryForList("""
                    WITH intervals AS (
                    """+downtime.sql()+"""
                    ), grouped AS (
                        SELECT "deviceId","deviceCode",range_agg(tstzrange(start,"end",'[)')) AS merged
                        FROM intervals GROUP BY "deviceId","deviceCode"
                    )
                    SELECT "deviceId","deviceCode",sum(extract(epoch FROM upper(r)-lower(r)))::text AS seconds
                    FROM grouped CROSS JOIN LATERAL unnest(merged) AS r GROUP BY "deviceId","deviceCode" ORDER BY "deviceCode"
                    """,downtime.args()),
                "cost",jdbc.queryForList("""
                    SELECT currency,coalesce(sum(cost::numeric),0)::text AS cost,count(*) FILTER (WHERE cost IS NULL)::text AS "missingPrices" FROM (
                    """+cost.sql()+") rows GROUP BY currency ORDER BY currency NULLS LAST",cost.args()));
    }

    @GetMapping("/{metric}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object detail(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                         @PathVariable Metric metric,@RequestParam LocalDate from,@RequestParam LocalDate through,
                         @RequestParam(defaultValue="0") @Min(0) int offset) {
        var window=window(factory,UUID.fromString(actor),from,through);
        var query=query(factory,metric,window);
        var args=new java.util.ArrayList<>(List.of(query.args()));
        args.add(offset);
        return jdbc.queryForList("SELECT * FROM ("+query.sql()+") rows ORDER BY "+metric.order+" LIMIT 100 OFFSET ?",args.toArray());
    }

    private Window window(UUID factory,UUID actor,LocalDate from,LocalDate through) {
        access.require(factory,actor,false,ANALYST);
        if(from.isBefore(LocalDate.of(2000,1,1))||through.isAfter(LocalDate.of(2200,1,1))
                ||through.isBefore(from)||through.isAfter(from.plusDays(365))) throw ApiException.invalid("请选择不超过 366 天的有效日期区间。");
        String zone=(String)data.require("SELECT time_zone FROM factory WHERE id=?",factory).get("time_zone");
        var clock=jdbc.queryForObject("SELECT transaction_timestamp()",(row,index)->row.getObject(1,OffsetDateTime.class));
        var timeZone=ZoneId.of(zone);
        var start=from.atStartOfDay(timeZone).toOffsetDateTime();
        var end=through.plusDays(1).atStartOfDay(timeZone).toOffsetDateTime();
        return new Window(zone,from,through,clock.atZoneSameInstant(timeZone).toLocalDate(),start,end,clock);
    }

    private static Query query(UUID factory,Metric metric,Window window) {
        var start=window.start();
        var end=window.end();
        var cutoff=window.now().isBefore(end)?window.now():end;
        return switch(metric) {
            case delivery -> new Query(DELIVERY,new Object[]{window.zone(),factory,window.from(),window.through(),window.today()});
            case incoming -> new Query(INCOMING,new Object[]{factory,start,end});
            case stock -> new Query(STOCK,new Object[]{factory});
            case downtime -> new Query(DOWNTIME,new Object[]{start,cutoff,cutoff,factory,cutoff,cutoff,start,cutoff,start});
            case cost -> new Query(COST,new Object[]{factory,start,end});
        };
    }

    enum Metric {
        delivery("\"dueDate\",id"),incoming("\"approvedAt\",id"),stock("\"materialCode\",\"lotId\",\"locationId\""),
        downtime("start,id"),cost("\"occurredAt\",id");
        final String order;
        Metric(String order) { this.order=order; }
    }

    record Window(String zone,LocalDate from,LocalDate through,LocalDate today,OffsetDateTime start,OffsetDateTime end,OffsetDateTime now) {}
    record Query(String sql,Object[] args) {}
}
