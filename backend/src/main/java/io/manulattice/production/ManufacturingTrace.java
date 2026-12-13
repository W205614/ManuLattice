package io.manulattice.production;

import static io.manulattice.identity.IdentityTypes.Role.*;

import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.operations.BusinessData;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ManufacturingTrace {
    private final JdbcTemplate jdbc;
    private final BusinessData data;
    private final FactoryAuthorization access;

    ManufacturingTrace(JdbcTemplate jdbc,BusinessData data,FactoryAuthorization access) {
        this.jdbc=jdbc;this.data=data;this.access=access;
    }

    public enum Target {
        lot("stock_lot"), receipt("goods_receipt"), shipment("shipment"), execution("execution_batch");
        final String table;
        Target(String table) { this.table=table; }
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> query(UUID factory,UUID actor,Target target,UUID id,boolean forward,int offset,int size) {
        return query(factory,actor,target,"id",id,forward,offset,size);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> queryByNumber(UUID factory,UUID actor,Target target,String number,boolean forward,int offset,int size) {
        return query(factory,actor,target,"number",number,forward,offset,size);
    }

    private static final String GRAPH = """
                WITH RECURSIVE scope AS (SELECT ?::uuid AS factory_id,?::boolean AS forward),
                edges(source_kind,source_id,dest_kind,dest_id) AS (
                    SELECT 'purchase',l.order_id,'receipt',l.receipt_id FROM goods_receipt_line l JOIN scope USING(factory_id)
                    UNION SELECT 'receipt',r.receipt_id,'lot',l.id FROM stock_lot l JOIN goods_receipt_line r
                        ON (l.factory_id,l.receipt_line_id)=(r.factory_id,r.id) JOIN scope ON scope.factory_id=l.factory_id
                        WHERE l.parent_id IS NULL
                    UNION SELECT 'lot',l.parent_id,'lot',l.id FROM stock_lot l JOIN scope USING(factory_id) WHERE l.parent_id IS NOT NULL
                    UNION SELECT 'lot',u.lot_id,'execution',u.execution_id FROM material_usage u JOIN scope USING(factory_id)
                    UNION SELECT 'lot',e.rework_lot_id,'execution',e.id FROM execution_batch e JOIN scope USING(factory_id)
                        WHERE e.rework_consumed_at IS NOT NULL
                    UNION SELECT 'execution',l.execution_id,'lot',l.id FROM stock_lot l JOIN scope USING(factory_id) WHERE l.execution_id IS NOT NULL
                    UNION SELECT 'lot',l.lot_id,'shipmentLine',l.id FROM shipment_line l JOIN scope USING(factory_id)
                    UNION SELECT 'shipmentLine',l.id,'shipment',l.shipment_id FROM shipment_line l JOIN scope USING(factory_id)
                ),
                directed AS (
                    SELECT CASE WHEN forward THEN source_kind ELSE dest_kind END AS source_kind,
                           CASE WHEN forward THEN source_id ELSE dest_id END AS source_id,
                           CASE WHEN forward THEN dest_kind ELSE source_kind END AS dest_kind,
                           CASE WHEN forward THEN dest_id ELSE source_id END AS dest_id FROM edges CROSS JOIN scope
                ),
                reached(kind,id) AS (
                    SELECT ?::text,?::uuid
                    UNION SELECT e.dest_kind,e.dest_id FROM reached r JOIN directed e ON (r.kind,r.id)=(e.source_kind,e.source_id)
                )
                """;

    private Map<String,Object> query(UUID factory,UUID actor,Target target,String column,Object reference,boolean forward,int offset,int size) {
        access.require(factory,actor,false,PLANNER,WAREHOUSE,QUALITY_INSPECTOR,QUALITY_APPROVER,OPERATOR,INVESTIGATOR);
        var root=data.require("SELECT id,number FROM "+target.table+" WHERE factory_id=? AND "+column+"=?",factory,reference);
        var id=BusinessData.id(root,"id");
        var nodes=jdbc.queryForList(GRAPH+"""
                ,
                display AS (
                    SELECT k.kind,k.id,l.number,l.state,
                        (SELECT coalesce(sum(b.on_hand),0)::text FROM stock_balance b WHERE (b.factory_id,b.lot_id)=(l.factory_id,l.id)) AS quantity,
                        l.parent_id AS related_id,m.unit,r.quantity::text AS "sourceQuantity",e.produced::text AS "producedQuantity",l.version::text AS version
                    FROM reached k JOIN stock_lot l ON k.id=l.id
                        JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
                        LEFT JOIN goods_receipt_line r ON (l.factory_id,l.receipt_line_id)=(r.factory_id,r.id)
                        LEFT JOIN execution_batch e ON (l.factory_id,l.execution_id)=(e.factory_id,e.id)
                        JOIN scope ON scope.factory_id=l.factory_id WHERE k.kind='lot'
                    UNION ALL SELECT k.kind,k.id,r.number,NULL,NULL,NULL,NULL,NULL,NULL,r.version::text FROM reached k JOIN goods_receipt r ON k.id=r.id
                        JOIN scope USING(factory_id) WHERE k.kind='receipt'
                    UNION ALL SELECT k.kind,k.id,p.number,p.state,NULL,NULL,NULL,NULL,NULL,p.version::text FROM reached k JOIN purchase_order p ON k.id=p.id
                        JOIN scope USING(factory_id) WHERE k.kind='purchase'
                    UNION ALL SELECT k.kind,k.id,e.number,e.state,e.produced::text,e.work_order_id,NULL,NULL,NULL,e.version::text FROM reached k JOIN execution_batch e ON k.id=e.id
                        JOIN scope USING(factory_id) WHERE k.kind='execution'
                    UNION ALL SELECT k.kind,k.id,s.number,NULL,NULL,s.order_line_id,NULL,NULL,NULL,'1' FROM reached k JOIN shipment s ON k.id=s.id
                        JOIN scope USING(factory_id) WHERE k.kind='shipment'
                    UNION ALL SELECT k.kind,k.id,s.number,NULL,l.quantity::text,s.id,m.unit,NULL,NULL,'1'
                        FROM reached k JOIN shipment_line l ON k.id=l.id
                        JOIN shipment s ON (l.factory_id,l.shipment_id)=(s.factory_id,s.id)
                        JOIN stock_lot b ON (l.factory_id,l.lot_id)=(b.factory_id,b.id)
                        JOIN material m ON (b.factory_id,b.material_id)=(m.factory_id,m.id)
                        JOIN scope ON scope.factory_id=l.factory_id
                        WHERE k.kind='shipmentLine'
                ), candidates AS (
                    SELECT kind,id,number,state,quantity,related_id AS "relatedId",unit,"sourceQuantity","producedQuantity",version
                    FROM display ORDER BY kind,number,id LIMIT ? OFFSET ?
                ), page AS (
                    SELECT * FROM candidates ORDER BY kind,number,id LIMIT ?
                ), links AS (
                    SELECT d.source_kind,d.source_id,
                           string_agg(t.kind||':'||t.id::text,',' ORDER BY t.kind,t.number,t.id) AS targets
                    FROM directed d JOIN page s ON (d.source_kind,d.source_id)=(s.kind,s.id)
                    JOIN page t ON (d.dest_kind,d.dest_id)=(t.kind,t.id)
                    GROUP BY d.source_kind,d.source_id
                )
                SELECT p.*,l.targets,(SELECT count(*)>? FROM candidates) AS more
                FROM page p LEFT JOIN links l ON (p.kind,p.id)=(l.source_kind,l.source_id)
                ORDER BY p.kind,p.number,p.id
                """,factory,forward,target.name(),id,size+1,offset,size,size);
        boolean more=!nodes.isEmpty() && Boolean.TRUE.equals(nodes.getFirst().get("more"));
        for(var node:nodes) {
            node.remove("more");
            String targets=(String)node.remove("targets");
            node.put("targets",targets==null?List.of():List.of(targets.split(",")));
            if("execution".equals(node.get("kind"))) attachExecution(factory,node);
        }
        return Map.of("targetType",target.name(),"targetId",id,"targetNumber",root.get("number"),"forward",forward,"nodes",nodes,"hasMore",more);
    }

    List<Impact> recallImpact(UUID factory, UUID source) {
        return jdbc.query(GRAPH+"""
                , lots AS (
                    SELECT l.factory_id,l.id,l.number,l.state,m.unit,coalesce(sum(b.on_hand),0) AS quantity
                    FROM reached r JOIN scope ON r.kind='lot'
                    JOIN stock_lot l ON (l.factory_id,l.id)=(scope.factory_id,r.id)
                    JOIN material m ON (m.factory_id,m.id)=(l.factory_id,l.material_id)
                    LEFT JOIN stock_balance b ON (b.factory_id,b.lot_id)=(l.factory_id,l.id)
                    GROUP BY l.factory_id,l.id,l.number,l.state,m.unit
                ), impacts AS (
                    SELECT 'LOT' AS kind,l.id,l.number,l.unit,l.quantity,null::uuid AS execution_id,null::uuid AS work_id,
                           (l.quantity>0 OR l.state='REWORK_HELD') AS actionable,
                           ((l.quantity>0 AND l.state IN ('RELEASED','PENDING_INSPECTION')) OR l.state='REWORK_HELD') AS blocked
                    FROM lots l
                    UNION ALL
                    SELECT 'LINE_SIDE',i.id,l.number||' / '||e.number,l.unit,i.issued-i.consumed-i.returned,e.id,e.work_order_id,true,true
                    FROM lots l JOIN material_issue i ON (i.factory_id,i.lot_id)=(l.factory_id,l.id)
                    JOIN execution_batch e ON (e.factory_id,e.id)=(i.factory_id,i.execution_id)
                    WHERE i.issued>i.consumed+i.returned
                    UNION ALL
                    SELECT 'WIP',e.id,e.number,m.unit,e.target,e.id,e.work_order_id,
                           e.state IN ('PLANNED','RUNNING'),e.state IN ('PLANNED','RUNNING')
                    FROM reached r JOIN scope ON r.kind='execution'
                    JOIN execution_batch e ON (e.factory_id,e.id)=(scope.factory_id,r.id)
                    JOIN work_order w ON (w.factory_id,w.id)=(e.factory_id,e.work_order_id)
                    JOIN material m ON (m.factory_id,m.id)=(w.factory_id,w.material_id)
                    UNION ALL
                    SELECT 'SHIPMENT',i.id,s.number,l.unit,i.quantity,null::uuid,null::uuid,true,false
                    FROM lots l JOIN shipment_line i ON (i.factory_id,i.lot_id)=(l.factory_id,l.id)
                    JOIN shipment s ON (s.factory_id,s.id)=(i.factory_id,i.shipment_id)
                )
                SELECT kind,id,number,unit,quantity::text,execution_id,work_id,actionable,blocked
                FROM impacts ORDER BY kind,number,id
                """, (row,index) -> new Impact(row.getString("kind"),row.getObject("id",UUID.class),row.getString("number"),
                row.getString("unit"),row.getString("quantity"),row.getObject("execution_id",UUID.class),
                row.getObject("work_id",UUID.class),row.getBoolean("actionable"),row.getBoolean("blocked")),factory,true,"lot",source);
    }

    record Impact(String kind, UUID id, String number, String unit, String quantity, UUID executionId,
                  UUID workId, boolean actionable, boolean blocked) {
        String key() { return kind+":"+id; }
    }

    private void attachExecution(UUID factory,Map<String,Object> node) {
        node.put("steps",jdbc.queryForList("""
                SELECT s.position,o.code AS "operationCode",d.code AS "deviceCode",s.state,s.good::text,s.bad::text,
                    s.started_at AS "startedAt",s.finished_at AS "finishedAt"
                FROM execution_step s JOIN operation_definition o ON (s.factory_id,s.operation_id)=(o.factory_id,o.id)
                LEFT JOIN device d ON (s.factory_id,s.actual_device_id)=(d.factory_id,d.id)
                WHERE s.factory_id=? AND s.execution_id=? ORDER BY s.position
                """,factory,node.get("id")));
        node.put("inputs",jdbc.queryForList("""
                WITH used AS (
                    SELECT factory_id,execution_id,lot_id,quantity FROM material_usage WHERE factory_id=? AND execution_id=?
                    UNION ALL SELECT factory_id,id,rework_lot_id,target FROM execution_batch
                    WHERE factory_id=? AND id=? AND rework_consumed_at IS NOT NULL
                )
                SELECT u.lot_id AS "lotId",l.number,sum(u.quantity)::text AS quantity,m.code AS "materialCode",m.unit
                FROM used u JOIN stock_lot l ON (u.factory_id,u.lot_id)=(l.factory_id,l.id)
                JOIN material m ON (l.factory_id,l.material_id)=(m.factory_id,m.id)
                GROUP BY u.lot_id,l.number,m.code,m.unit ORDER BY l.number
                """,factory,node.get("id"),factory,node.get("id")));
    }
}
