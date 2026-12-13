-- Retain each application when a new one follows a return or withdrawal.
ALTER TABLE execution_exception
    DROP CONSTRAINT execution_exception_state_check,
    DROP CONSTRAINT execution_exception_factory_id_execution_id_key,
    ADD CHECK (state IN ('PENDING','APPROVED','RETURNED','CANCELLED','EXPIRED'));
UPDATE execution_exception x SET state='EXPIRED',version=x.version+1
FROM execution_batch e
WHERE (x.factory_id,x.execution_id)=(e.factory_id,e.id) AND x.state='PENDING' AND e.state<>'RUNNING';
CREATE UNIQUE INDEX pending_exception_once ON execution_exception(factory_id,execution_id) WHERE state='PENDING';

-- Before V6 these movements reduced finished stock without freeing production capacity.
WITH losses AS (
    SELECT e.factory_id,e.id,-sum(m.on_hand_delta)::bigint AS quantity
    FROM stock_movement m JOIN stock_lot l ON (m.factory_id,m.lot_id)=(l.factory_id,l.id)
    JOIN execution_batch e ON (l.factory_id,l.execution_id)=(e.factory_id,e.id)
    JOIN work_order w ON (e.factory_id,e.work_order_id)=(w.factory_id,w.id)
    WHERE m.kind IN ('COUNT_LOSS','MAINTENANCE_SPARE') AND w.state<>'CLOSED'
    GROUP BY e.factory_id,e.id
), released AS (
    UPDATE execution_batch e SET released_quota=e.released_quota+l.quantity,version=e.version+1
    FROM losses l WHERE (e.factory_id,e.id)=(l.factory_id,l.id)
    RETURNING e.factory_id,e.work_order_id,l.quantity
)
UPDATE work_order w SET allocated=w.allocated-r.quantity,version=w.version+1
FROM (SELECT factory_id,work_order_id,sum(quantity)::bigint AS quantity
      FROM released GROUP BY factory_id,work_order_id) r
WHERE (w.factory_id,w.id)=(r.factory_id,r.work_order_id);
