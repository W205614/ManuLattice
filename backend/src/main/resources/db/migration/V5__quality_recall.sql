CREATE TABLE quality_recall (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('RECALL-' || nextval('document_number')),
    source_lot_id uuid NOT NULL,
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 1000),
    state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN','PENDING','CLOSED')),
    version bigint NOT NULL DEFAULT 1,
    opened_by uuid NOT NULL,
    opened_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    snapshot_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    submitted_by uuid,
    closed_by uuid,
    closed_at timestamptz,
    decision_note text,
    PRIMARY KEY (factory_id,id),
    UNIQUE (factory_id,number),
    FOREIGN KEY (factory_id,source_lot_id) REFERENCES stock_lot(factory_id,id),
    FOREIGN KEY (factory_id,opened_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,submitted_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,closed_by) REFERENCES factory_membership(factory_id,account_id),
    CHECK ((state IN ('PENDING','CLOSED')) = (submitted_by IS NOT NULL)),
    CHECK ((state='CLOSED') = (closed_by IS NOT NULL AND closed_at IS NOT NULL)),
    CHECK (closed_by IS NULL OR (closed_by<>opened_by AND closed_by<>submitted_by))
);
CREATE UNIQUE INDEX active_quality_recall_source ON quality_recall(factory_id,source_lot_id) WHERE state<>'CLOSED';

CREATE TABLE quality_recall_item (
    factory_id uuid NOT NULL,
    recall_id uuid NOT NULL,
    id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('LOT','LINE_SIDE','WIP','SHIPMENT')),
    target_id uuid NOT NULL,
    target_number text NOT NULL,
    quantity numeric NOT NULL CHECK (quantity>=0),
    unit text NOT NULL,
    execution_id uuid,
    work_id uuid,
    version bigint NOT NULL DEFAULT 1,
    found_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    owner_id uuid,
    completed_at timestamptz,
    evidence text,
    PRIMARY KEY (factory_id,recall_id,id),
    UNIQUE (factory_id,recall_id,kind,target_id),
    FOREIGN KEY (factory_id,recall_id) REFERENCES quality_recall(factory_id,id),
    FOREIGN KEY (factory_id,owner_id) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id),
    FOREIGN KEY (factory_id,work_id) REFERENCES work_order(factory_id,id),
    CHECK ((completed_at IS NULL AND evidence IS NULL) OR
           (completed_at IS NOT NULL AND owner_id IS NOT NULL AND length(btrim(evidence)) BETWEEN 1 AND 1000))
);
CREATE INDEX quality_recall_item_owner ON quality_recall_item(factory_id,owner_id,recall_id);
GRANT SELECT, INSERT, UPDATE ON quality_recall, quality_recall_item TO manulattice_app;
