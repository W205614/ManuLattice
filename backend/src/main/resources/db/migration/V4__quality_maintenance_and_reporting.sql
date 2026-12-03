CREATE TABLE process_spec (
    factory_id uuid NOT NULL, id uuid NOT NULL, material_id uuid NOT NULL, revision bigint NOT NULL,
    version bigint NOT NULL DEFAULT 1, criteria text NOT NULL,
    state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','DISABLED')),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,material_id,revision),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id)
);
CREATE UNIQUE INDEX process_spec_published ON process_spec(factory_id,material_id) WHERE state='PUBLISHED';
ALTER TABLE route_operation ADD COLUMN process_spec_id uuid,
    ADD FOREIGN KEY (factory_id,process_spec_id) REFERENCES process_spec(factory_id,id);
ALTER TABLE execution_step ADD COLUMN process_spec_id uuid,
    ADD FOREIGN KEY (factory_id,process_spec_id) REFERENCES process_spec(factory_id,id);
ALTER TABLE execution_step DROP CONSTRAINT execution_step_state_check;
ALTER TABLE execution_step ADD CHECK (state IN ('PLANNED','RUNNING','DONE','ABORTED'));
CREATE TABLE process_inspection (
    factory_id uuid NOT NULL, id uuid NOT NULL, step_id uuid NOT NULL, quantity bigint NOT NULL CHECK (quantity>0),
    version bigint NOT NULL DEFAULT 1, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','PENDING','APPROVED')),
    passed boolean, evidence text, submitted_by uuid, decided_by uuid,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,step_id),
    FOREIGN KEY (factory_id,step_id) REFERENCES execution_step(factory_id,id),
    FOREIGN KEY (factory_id,submitted_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,decided_by) REFERENCES factory_membership(factory_id,account_id)
);
CREATE TABLE execution_exception (
    factory_id uuid NOT NULL, id uuid NOT NULL, execution_id uuid NOT NULL,
    reason text NOT NULL, submitted_by uuid NOT NULL, decided_by uuid,
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','APPROVED')),
    version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,execution_id),
    FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id),
    FOREIGN KEY (factory_id,submitted_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,decided_by) REFERENCES factory_membership(factory_id,account_id)
);

ALTER TABLE stock_lot DROP CONSTRAINT stock_lot_state_check;
ALTER TABLE stock_lot ADD CHECK (state IN ('PENDING_INSPECTION','RELEASED','ISOLATED','SPLIT','REVERSED',
    'SCRAPPED','RETURNED_TO_SUPPLIER','REWORK_HELD','REWORK_CONSUMED'));
ALTER TABLE execution_batch ADD COLUMN rework_lot_id uuid, ADD COLUMN rework_consumed_at timestamptz,
    ADD CHECK (rework_consumed_at IS NULL OR rework_lot_id IS NOT NULL),
    ADD FOREIGN KEY (factory_id,rework_lot_id) REFERENCES stock_lot(factory_id,id);
CREATE UNIQUE INDEX active_rework_once ON execution_batch(factory_id,rework_lot_id)
    WHERE rework_lot_id IS NOT NULL AND state<>'CANCELLED';
CREATE TABLE lot_disposition (
    factory_id uuid NOT NULL, id uuid NOT NULL, lot_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('REINSPECT','SCRAP','RETURN_SUPPLIER','REWORK')),
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','APPROVED','RETURNED')),
    version bigint NOT NULL DEFAULT 1, reason text NOT NULL, quantity bigint NOT NULL CHECK (quantity>0),
    passed boolean, requested_by uuid NOT NULL, decided_by uuid, decision_reason text, decided_at timestamptz,
    original_iqc_id uuid, original_fqc_id uuid, prior_id uuid, new_execution_id uuid,
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,lot_id) REFERENCES stock_lot(factory_id,id),
    FOREIGN KEY (factory_id,original_iqc_id) REFERENCES incoming_inspection(factory_id,id),
    FOREIGN KEY (factory_id,original_fqc_id) REFERENCES final_inspection(factory_id,id),
    FOREIGN KEY (factory_id,prior_id) REFERENCES lot_disposition(factory_id,id),
    FOREIGN KEY (factory_id,new_execution_id) REFERENCES execution_batch(factory_id,id),
    FOREIGN KEY (factory_id,requested_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,decided_by) REFERENCES factory_membership(factory_id,account_id),
    CHECK ((original_iqc_id IS NULL) <> (original_fqc_id IS NULL)),
    CHECK ((kind='REINSPECT')=(passed IS NOT NULL))
);
CREATE UNIQUE INDEX lot_disposition_pending ON lot_disposition(factory_id,lot_id) WHERE state='PENDING';
CREATE INDEX reservation_lot_lookup ON stock_reservation(factory_id,lot_id);
ALTER TABLE incoming_inspection ADD COLUMN approved_at timestamptz;
UPDATE incoming_inspection i SET approved_at=(
    SELECT min(a.occurred_at) FROM audit_event a
    WHERE a.factory_id=i.factory_id AND a.object_id=i.id AND a.action='IQC_APPROVED'
) WHERE i.state='APPROVED';

CREATE TABLE supplier_correction (
    factory_id uuid NOT NULL, id uuid NOT NULL, supplier_id uuid NOT NULL, lot_id uuid NOT NULL,
    title text NOT NULL, problem text NOT NULL, reply text, review text,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','AWAITING_SUPPLIER','AWAITING_REVIEW','CLOSED')),
    version bigint NOT NULL DEFAULT 1, disposition_id uuid,
    PRIMARY KEY (factory_id,id),
    FOREIGN KEY (factory_id,supplier_id) REFERENCES supplier(factory_id,id),
    FOREIGN KEY (factory_id,lot_id) REFERENCES stock_lot(factory_id,id),
    FOREIGN KEY (factory_id,disposition_id) REFERENCES lot_disposition(factory_id,id)
);
CREATE TABLE correction_attachment (
    factory_id uuid NOT NULL, id uuid NOT NULL, correction_id uuid NOT NULL, name text NOT NULL,
    content_type text NOT NULL CHECK (content_type IN ('text/plain','application/pdf')),
    size_bytes integer NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
    sha256 char(64) NOT NULL, share_with_supplier boolean NOT NULL,
    created_by uuid NOT NULL, allow_model boolean NOT NULL DEFAULT false,
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,correction_id) REFERENCES supplier_correction(factory_id,id),
    FOREIGN KEY (factory_id,created_by) REFERENCES factory_membership(factory_id,account_id),
    CHECK (NOT allow_model OR content_type='text/plain')
);
CREATE TABLE correction_attachment_payload (
    factory_id uuid NOT NULL, attachment_id uuid NOT NULL, content bytea NOT NULL,
    PRIMARY KEY (factory_id,attachment_id),
    FOREIGN KEY (factory_id,attachment_id) REFERENCES correction_attachment(factory_id,id)
);

CREATE TABLE maintenance_task (
    factory_id uuid NOT NULL, id uuid NOT NULL, device_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('INSPECTION','SERVICE','REPAIR')),
    state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN','IN_PROGRESS','COMPLETE')),
    description text NOT NULL, version bigint NOT NULL DEFAULT 1, interval_days integer CHECK (interval_days>0),
    due_date date, assignee uuid, completion text,
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,device_id) REFERENCES device(factory_id,id),
    FOREIGN KEY (factory_id,assignee) REFERENCES factory_membership(factory_id,account_id),
    CHECK ((kind='REPAIR')=(due_date IS NULL)), CHECK (kind<>'REPAIR' OR interval_days IS NULL)
);
CREATE TABLE device_downtime (
    factory_id uuid NOT NULL, id uuid NOT NULL, device_id uuid NOT NULL, task_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('PLANNED','ACTUAL')), version bigint NOT NULL DEFAULT 1,
    starts_at timestamptz NOT NULL, ends_at timestamptz,
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,device_id) REFERENCES device(factory_id,id),
    FOREIGN KEY (factory_id,task_id) REFERENCES maintenance_task(factory_id,id),
    CHECK (ends_at IS NULL OR ends_at>starts_at), CHECK (kind<>'PLANNED' OR ends_at IS NOT NULL)
);
CREATE UNIQUE INDEX device_downtime_open ON device_downtime(factory_id,device_id) WHERE ends_at IS NULL;
CREATE INDEX device_downtime_window ON device_downtime(factory_id,device_id,starts_at,ends_at);
CREATE TABLE maintenance_spare (
    factory_id uuid NOT NULL, id uuid NOT NULL, task_id uuid NOT NULL, lot_id uuid NOT NULL, location_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity>0),
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,task_id) REFERENCES maintenance_task(factory_id,id),
    FOREIGN KEY (factory_id,lot_id,location_id) REFERENCES stock_balance(factory_id,lot_id,location_id)
);

GRANT SELECT, INSERT, UPDATE ON process_spec, process_inspection, execution_exception, lot_disposition,
    supplier_correction, maintenance_task, device_downtime TO manulattice_app;
GRANT SELECT, INSERT ON correction_attachment, correction_attachment_payload, maintenance_spare TO manulattice_app;
