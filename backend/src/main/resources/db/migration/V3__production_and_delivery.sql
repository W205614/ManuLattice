CREATE TABLE customer (
    factory_id uuid NOT NULL REFERENCES factory(id), id uuid NOT NULL, code text NOT NULL, name text NOT NULL,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,code)
);
CREATE TABLE operation_definition (
    factory_id uuid NOT NULL REFERENCES factory(id), id uuid NOT NULL, code text NOT NULL, name text NOT NULL,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,code)
);
CREATE TABLE bill_of_materials (
    factory_id uuid NOT NULL, id uuid NOT NULL, material_id uuid NOT NULL, revision bigint NOT NULL,
    version bigint NOT NULL DEFAULT 1, state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','DISABLED')),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,material_id,revision),
    UNIQUE (factory_id,id,material_id),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id)
);
CREATE UNIQUE INDEX bom_published ON bill_of_materials(factory_id,material_id) WHERE state='PUBLISHED';
CREATE TABLE bom_component (
    factory_id uuid NOT NULL, bom_id uuid NOT NULL, material_id uuid NOT NULL, units bigint NOT NULL CHECK (units>0),
    PRIMARY KEY (factory_id,bom_id,material_id),
    FOREIGN KEY (factory_id,bom_id) REFERENCES bill_of_materials(factory_id,id),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id)
);
CREATE TABLE process_route (
    factory_id uuid NOT NULL, id uuid NOT NULL, material_id uuid NOT NULL, revision bigint NOT NULL,
    version bigint NOT NULL DEFAULT 1, state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','DISABLED')),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,material_id,revision),
    UNIQUE (factory_id,id,material_id),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id)
);
CREATE UNIQUE INDEX route_published ON process_route(factory_id,material_id) WHERE state='PUBLISHED';
CREATE TABLE route_operation (
    factory_id uuid NOT NULL, route_id uuid NOT NULL, position integer NOT NULL CHECK (position>0),
    operation_id uuid NOT NULL, setup_minutes integer NOT NULL CHECK (setup_minutes>=0),
    unit_minutes integer NOT NULL CHECK (unit_minutes>0),
    PRIMARY KEY (factory_id,route_id,position),
    FOREIGN KEY (factory_id,route_id) REFERENCES process_route(factory_id,id),
    FOREIGN KEY (factory_id,operation_id) REFERENCES operation_definition(factory_id,id)
);
CREATE TABLE device (
    factory_id uuid NOT NULL REFERENCES factory(id), id uuid NOT NULL, code text NOT NULL, name text NOT NULL,
    enabled boolean NOT NULL DEFAULT true, version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,code)
);
CREATE TABLE device_capability (
    factory_id uuid NOT NULL, device_id uuid NOT NULL, operation_id uuid NOT NULL,
    PRIMARY KEY (factory_id,device_id,operation_id),
    FOREIGN KEY (factory_id,device_id) REFERENCES device(factory_id,id),
    FOREIGN KEY (factory_id,operation_id) REFERENCES operation_definition(factory_id,id)
);
CREATE TABLE device_shift (
    factory_id uuid NOT NULL, device_id uuid NOT NULL, weekday smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    start_time time NOT NULL, end_time time NOT NULL CHECK (end_time>start_time),
    PRIMARY KEY (factory_id,device_id,weekday,start_time),
    FOREIGN KEY (factory_id,device_id) REFERENCES device(factory_id,id)
);

CREATE TABLE sales_order (
    factory_id uuid NOT NULL REFERENCES factory(id), id uuid NOT NULL, customer_id uuid NOT NULL,
    number text NOT NULL DEFAULT ('SO-' || nextval('document_number')), due_date date NOT NULL,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','CONFIRMED','PARTIAL','SHIPPED','CLOSED')),
    version bigint NOT NULL DEFAULT 1, created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,number),
    FOREIGN KEY (factory_id,customer_id) REFERENCES customer(factory_id,id)
);
CREATE TABLE sales_line (
    factory_id uuid NOT NULL, id uuid NOT NULL, order_id uuid NOT NULL, material_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity>0), shipped bigint NOT NULL DEFAULT 0 CHECK (shipped BETWEEN 0 AND quantity),
    bom_id uuid, version bigint NOT NULL DEFAULT 1, close_reason text, demand_at timestamptz,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,id,material_id),
    FOREIGN KEY (factory_id,order_id) REFERENCES sales_order(factory_id,id),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id),
    FOREIGN KEY (factory_id,bom_id,material_id) REFERENCES bill_of_materials(factory_id,id,material_id)
);
ALTER TABLE purchase_application ADD COLUMN demand_line_id uuid, ADD COLUMN demand_bom_id uuid,
    ADD COLUMN demand_calculated_at timestamptz;
ALTER TABLE purchase_application ADD FOREIGN KEY (factory_id,demand_line_id) REFERENCES sales_line(factory_id,id);
ALTER TABLE purchase_application ADD FOREIGN KEY (factory_id,demand_bom_id) REFERENCES bill_of_materials(factory_id,id);
ALTER TABLE purchase_application_line ADD COLUMN demand_quantity bigint CHECK (demand_quantity > 0);
CREATE TABLE work_order (
    factory_id uuid NOT NULL, id uuid NOT NULL, sales_line_id uuid NOT NULL, material_id uuid NOT NULL, bom_id uuid NOT NULL,
    route_id uuid NOT NULL, target bigint NOT NULL CHECK (target>0),
    allocated bigint NOT NULL DEFAULT 0 CHECK (allocated BETWEEN 0 AND target),
    state text NOT NULL DEFAULT 'RELEASED' CHECK (state IN ('RELEASED','RUNNING','CLOSED')),
    number text NOT NULL DEFAULT ('WO-' || nextval('document_number')), version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,number), UNIQUE (factory_id,sales_line_id),
    FOREIGN KEY (factory_id,sales_line_id,material_id) REFERENCES sales_line(factory_id,id,material_id),
    FOREIGN KEY (factory_id,bom_id,material_id) REFERENCES bill_of_materials(factory_id,id,material_id),
    FOREIGN KEY (factory_id,route_id,material_id) REFERENCES process_route(factory_id,id,material_id)
);
CREATE TABLE execution_batch (
    factory_id uuid NOT NULL, id uuid NOT NULL, work_order_id uuid NOT NULL, target bigint NOT NULL CHECK (target>0),
    number text NOT NULL DEFAULT ('RUN-' || nextval('document_number')),
    state text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED','RUNNING','FINISHED','CANCELLED')),
    version bigint NOT NULL DEFAULT 1, produced bigint NOT NULL DEFAULT 0 CHECK (produced BETWEEN 0 AND target),
    released_quota bigint NOT NULL DEFAULT 0 CHECK (released_quota BETWEEN 0 AND target), settlement_reason text,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,number),
    FOREIGN KEY (factory_id,work_order_id) REFERENCES work_order(factory_id,id)
);
CREATE TABLE execution_step (
    factory_id uuid NOT NULL, id uuid NOT NULL, execution_id uuid NOT NULL, position integer NOT NULL CHECK (position>0),
    operation_id uuid NOT NULL, setup_minutes integer NOT NULL, unit_minutes integer NOT NULL,
    state text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED','RUNNING','DONE')),
    version bigint NOT NULL DEFAULT 1, actual_device_id uuid, started_at timestamptz, finished_at timestamptz,
    input bigint NOT NULL DEFAULT 0 CHECK (input>=0), good bigint NOT NULL DEFAULT 0 CHECK (good BETWEEN 0 AND input),
    bad bigint NOT NULL DEFAULT 0 CHECK (bad BETWEEN 0 AND input-good), discrepancy_reason text,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,execution_id,position),
    FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id),
    FOREIGN KEY (factory_id,operation_id) REFERENCES operation_definition(factory_id,id),
    FOREIGN KEY (factory_id,actual_device_id) REFERENCES device(factory_id,id)
);
CREATE UNIQUE INDEX device_active_step ON execution_step(factory_id,actual_device_id) WHERE state='RUNNING';
CREATE TABLE device_booking (
    factory_id uuid NOT NULL, id uuid NOT NULL, step_id uuid NOT NULL, device_id uuid NOT NULL,
    starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
    active boolean NOT NULL DEFAULT true, replaced_by uuid,
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,step_id) REFERENCES execution_step(factory_id,id),
    FOREIGN KEY (factory_id,device_id) REFERENCES device(factory_id,id),
    FOREIGN KEY (factory_id,replaced_by) REFERENCES device_booking(factory_id,id)
);
CREATE UNIQUE INDEX step_active_booking ON device_booking(factory_id,step_id) WHERE active;
CREATE INDEX device_booking_window ON device_booking(factory_id,device_id,starts_at,ends_at) WHERE active;

ALTER TABLE stock_reservation ADD COLUMN execution_id uuid,
    ADD COLUMN issued bigint NOT NULL DEFAULT 0,
    ADD COLUMN released bigint NOT NULL DEFAULT 0,
    ADD CHECK (issued BETWEEN 0 AND quantity AND released BETWEEN 0 AND quantity-issued),
    ADD FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id);
CREATE INDEX reserve_execution ON stock_reservation(factory_id,execution_id,id);
CREATE TABLE material_issue (
    factory_id uuid NOT NULL, id uuid NOT NULL, execution_id uuid NOT NULL, reservation_id uuid NOT NULL,
    lot_id uuid NOT NULL, location_id uuid NOT NULL, issued bigint NOT NULL CHECK (issued>0),
    consumed bigint NOT NULL DEFAULT 0 CHECK (consumed BETWEEN 0 AND issued),
    returned bigint NOT NULL DEFAULT 0 CHECK (returned BETWEEN 0 AND issued-consumed), version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,id,lot_id,execution_id),
    FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id),
    FOREIGN KEY (factory_id,reservation_id) REFERENCES stock_reservation(factory_id,id),
    FOREIGN KEY (factory_id,lot_id,location_id) REFERENCES stock_balance(factory_id,lot_id,location_id)
);
CREATE TABLE material_usage (
    factory_id uuid NOT NULL, id uuid NOT NULL, execution_id uuid NOT NULL, issue_id uuid NOT NULL, lot_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity>0), occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id,id),
    FOREIGN KEY (factory_id,issue_id,lot_id,execution_id) REFERENCES material_issue(factory_id,id,lot_id,execution_id)
);
CREATE INDEX usage_by_lot ON material_usage(factory_id,lot_id,execution_id);
CREATE INDEX usage_by_execution ON material_usage(factory_id,execution_id,lot_id);
CREATE TABLE operation_report (
    factory_id uuid NOT NULL, id uuid NOT NULL, step_id uuid NOT NULL,
    good bigint NOT NULL CHECK (good>=0), bad bigint NOT NULL CHECK (bad>=0),
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,step_id) REFERENCES execution_step(factory_id,id),
    CHECK (good>0 OR bad>0)
);

ALTER TABLE stock_lot ALTER COLUMN receipt_line_id DROP NOT NULL,
    ADD COLUMN execution_id uuid,
    ADD CHECK ((receipt_line_id IS NULL) <> (execution_id IS NULL)),
    ADD FOREIGN KEY (factory_id,execution_id) REFERENCES execution_batch(factory_id,id);
ALTER TABLE stock_lot DROP CONSTRAINT stock_lot_state_check;
ALTER TABLE stock_lot ADD CHECK (state IN ('PENDING_INSPECTION','RELEASED','ISOLATED','SPLIT','REVERSED','SCRAPPED'));
CREATE UNIQUE INDEX produced_once ON stock_lot(factory_id,execution_id) WHERE execution_id IS NOT NULL;
CREATE INDEX stock_lot_children ON stock_lot(factory_id,parent_id);
CREATE TABLE final_spec (
    factory_id uuid NOT NULL, id uuid NOT NULL, material_id uuid NOT NULL, revision bigint NOT NULL,
    version bigint NOT NULL DEFAULT 1, criteria text NOT NULL,
    state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','DISABLED')),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,material_id,revision),
    FOREIGN KEY (factory_id,material_id) REFERENCES material(factory_id,id)
);
CREATE UNIQUE INDEX final_spec_published ON final_spec(factory_id,material_id) WHERE state='PUBLISHED';
CREATE TABLE final_inspection (
    factory_id uuid NOT NULL, id uuid NOT NULL, lot_id uuid NOT NULL, spec_id uuid NOT NULL, location_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity>0), version bigint NOT NULL DEFAULT 1,
    number text NOT NULL DEFAULT ('FQC-' || nextval('document_number')),
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','PENDING','APPROVED','SCRAP_PENDING','SCRAPPED')),
    passed boolean, evidence text, submitted_by uuid, decided_by uuid, decision_reason text,
    scrap_requested_by uuid, scrap_reason text,
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,number), UNIQUE (factory_id,lot_id),
    FOREIGN KEY (factory_id,lot_id,location_id) REFERENCES stock_balance(factory_id,lot_id,location_id),
    FOREIGN KEY (factory_id,spec_id) REFERENCES final_spec(factory_id,id),
    FOREIGN KEY (factory_id,submitted_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,decided_by) REFERENCES factory_membership(factory_id,account_id),
    FOREIGN KEY (factory_id,scrap_requested_by) REFERENCES factory_membership(factory_id,account_id)
);
CREATE TABLE shipment (
    factory_id uuid NOT NULL, id uuid NOT NULL, order_line_id uuid NOT NULL,
    number text NOT NULL DEFAULT ('SHIP-' || nextval('document_number')),
    shipped_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id,id), UNIQUE (factory_id,number),
    FOREIGN KEY (factory_id,order_line_id) REFERENCES sales_line(factory_id,id)
);
CREATE TABLE shipment_line (
    factory_id uuid NOT NULL, id uuid NOT NULL, shipment_id uuid NOT NULL, lot_id uuid NOT NULL, location_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity>0),
    PRIMARY KEY (factory_id,id), FOREIGN KEY (factory_id,shipment_id) REFERENCES shipment(factory_id,id),
    FOREIGN KEY (factory_id,lot_id,location_id) REFERENCES stock_balance(factory_id,lot_id,location_id)
);
CREATE INDEX shipment_trace ON shipment_line(factory_id,lot_id,shipment_id);

GRANT SELECT, INSERT, UPDATE ON customer, operation_definition, bill_of_materials, process_route, device, sales_order,
    sales_line, work_order, execution_batch, execution_step, device_booking, material_issue, final_spec, final_inspection
    TO manulattice_app;
GRANT SELECT, INSERT, DELETE ON bom_component, route_operation, device_capability, device_shift TO manulattice_app;
GRANT DELETE ON sales_line TO manulattice_app;
GRANT UPDATE (issued,released) ON stock_reservation TO manulattice_app;
GRANT SELECT, INSERT ON material_usage, operation_report, shipment, shipment_line TO manulattice_app;
