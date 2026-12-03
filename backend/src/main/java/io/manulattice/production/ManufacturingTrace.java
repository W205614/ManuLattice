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

    private Map<String,Object> query(UUID factory,UUID actor,Target target,String column,Object reference,boolean forward,int offset,int size) {
        access.require(factory,actor,false,PLANNER,WAREHOUSE,QUALITY_INSPECTOR,QUALITY_APPROVER,OPERATOR,INVESTIGATOR);
        var root=data.require("SELECT id,number FROM "+target.table+" WHERE factory_id=? AND "+column+"=?",factory,reference);
        var id=BusinessData.id(root,"id");
        var nodes=jdbc.queryForList("""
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
                ),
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
                )
                SELECT kind,id,number,state,quantity,related_id AS "relatedId",unit,"sourceQuantity","producedQuantity",version
                FROM display ORDER BY kind,number,id LIMIT ? OFFSET ?
                """,factory,forward,target.name(),id,size+1,offset);
        boolean more=nodes.size()>size;
        var page=nodes.subList(0,Math.min(size,nodes.size()));
        for(var node:page) {
            if("execution".equals(node.get("kind"))) attachExecution(factory,node);
        }
        return Map.of("targetType",target.name(),"targetId",id,"targetNumber",root.get("number"),"forward",forward,"nodes",page,"hasMore",more);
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
