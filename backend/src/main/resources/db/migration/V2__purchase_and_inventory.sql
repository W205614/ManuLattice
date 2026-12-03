CREATE SEQUENCE document_number;

CREATE TABLE material (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    unit text NOT NULL,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, code)
);

CREATE TABLE stock_warehouse (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, code)
);

CREATE TABLE stock_location (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    warehouse_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, code),
    FOREIGN KEY (factory_id, warehouse_id) REFERENCES stock_warehouse(factory_id, id)
);

CREATE TABLE inspection_spec (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    material_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision > 0),
    version bigint NOT NULL DEFAULT 1,
    criteria text NOT NULL,
    state text NOT NULL CHECK (state IN ('DRAFT', 'PUBLISHED', 'DISABLED')),
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, material_id, revision),
    UNIQUE (factory_id, id, material_id),
    FOREIGN KEY (factory_id, material_id) REFERENCES material(factory_id, id)
);
CREATE UNIQUE INDEX inspection_spec_published ON inspection_spec (factory_id, material_id)
    WHERE state = 'PUBLISHED';

CREATE TABLE purchase_application (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('PR-' || nextval('document_number')),
    supplier_id uuid NOT NULL,
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    reason text NOT NULL,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PENDING', 'APPROVED')),
    version bigint NOT NULL DEFAULT 1,
    submitted_by uuid,
    decided_by uuid,
    decision_reason text,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    FOREIGN KEY (factory_id, supplier_id) REFERENCES supplier(factory_id, id),
    FOREIGN KEY (factory_id, submitted_by) REFERENCES factory_membership(factory_id, account_id),
    FOREIGN KEY (factory_id, decided_by) REFERENCES factory_membership(factory_id, account_id),
    CHECK (submitted_by IS DISTINCT FROM decided_by OR decided_by IS NULL)
);

CREATE TABLE purchase_application_line (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    application_id uuid NOT NULL,
    material_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    unit_price numeric(20, 4) NOT NULL CHECK (unit_price >= 0),
    position integer NOT NULL CHECK (position > 0),
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, application_id, position),
    FOREIGN KEY (factory_id, application_id) REFERENCES purchase_application(factory_id, id),
    FOREIGN KEY (factory_id, material_id) REFERENCES material(factory_id, id)
);

CREATE TABLE purchase_order (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('PO-' || nextval('document_number')),
    application_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'PARTIAL', 'RECEIVED', 'CLOSED')),
    version bigint NOT NULL DEFAULT 1,
    closed_reason text,
    sent_at timestamptz,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    UNIQUE (factory_id, application_id),
    FOREIGN KEY (factory_id, application_id) REFERENCES purchase_application(factory_id, id),
    FOREIGN KEY (factory_id, supplier_id) REFERENCES supplier(factory_id, id)
);

CREATE TABLE purchase_order_line (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    material_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    received bigint NOT NULL DEFAULT 0 CHECK (received >= 0 AND received <= quantity),
    unit_price numeric(20, 4) NOT NULL CHECK (unit_price >= 0),
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, order_id, id, material_id),
    FOREIGN KEY (factory_id, order_id) REFERENCES purchase_order(factory_id, id),
    FOREIGN KEY (factory_id, material_id) REFERENCES material(factory_id, id)
);

CREATE TABLE goods_receipt (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    number text NOT NULL DEFAULT ('GR-' || nextval('document_number')),
    version bigint NOT NULL DEFAULT 1,
    reversal_reason text,
    recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    UNIQUE (factory_id, id, order_id),
    FOREIGN KEY (factory_id, order_id) REFERENCES purchase_order(factory_id, id)
);

CREATE TABLE goods_receipt_line (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    receipt_id uuid NOT NULL,
    order_id uuid NOT NULL,
    order_line_id uuid NOT NULL,
    material_id uuid NOT NULL,
    location_id uuid NOT NULL,
    supplier_lot text NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    unit_price numeric(20, 4) NOT NULL,
    currency text NOT NULL,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, id, material_id),
    FOREIGN KEY (factory_id, receipt_id, order_id) REFERENCES goods_receipt(factory_id, id, order_id),
    FOREIGN KEY (factory_id, order_id, order_line_id, material_id)
        REFERENCES purchase_order_line(factory_id, order_id, id, material_id),
    FOREIGN KEY (factory_id, location_id) REFERENCES stock_location(factory_id, id)
);

CREATE TABLE stock_lot (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('LOT-' || nextval('document_number')),
    material_id uuid NOT NULL,
    receipt_line_id uuid NOT NULL,
    parent_id uuid,
    split_id uuid,
    state text NOT NULL CHECK (state IN ('PENDING_INSPECTION', 'RELEASED', 'ISOLATED', 'SPLIT', 'REVERSED')),
    version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    UNIQUE (factory_id, id, material_id, receipt_line_id),
    FOREIGN KEY (factory_id, receipt_line_id, material_id) REFERENCES goods_receipt_line(factory_id, id, material_id),
    FOREIGN KEY (factory_id, parent_id, material_id, receipt_line_id)
        REFERENCES stock_lot(factory_id, id, material_id, receipt_line_id)
);
CREATE UNIQUE INDEX stock_lot_receipt_root ON stock_lot (factory_id, receipt_line_id) WHERE parent_id IS NULL;

CREATE TABLE stock_balance (
    factory_id uuid NOT NULL,
    lot_id uuid NOT NULL,
    location_id uuid NOT NULL,
    on_hand bigint NOT NULL CHECK (on_hand >= 0),
    reserved bigint NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= on_hand),
    version bigint NOT NULL DEFAULT 1,
    PRIMARY KEY (factory_id, lot_id, location_id),
    FOREIGN KEY (factory_id, lot_id) REFERENCES stock_lot(factory_id, id),
    FOREIGN KEY (factory_id, location_id) REFERENCES stock_location(factory_id, id)
);

CREATE TABLE stock_movement (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    lot_id uuid NOT NULL,
    location_id uuid NOT NULL,
    document_id uuid NOT NULL,
    line_id uuid NOT NULL,
    kind text NOT NULL,
    on_hand_delta bigint NOT NULL,
    reserved_delta bigint NOT NULL,
    origin_document_id uuid,
    recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id, id),
    FOREIGN KEY (factory_id, lot_id, location_id) REFERENCES stock_balance(factory_id, lot_id, location_id),
    CHECK (on_hand_delta <> 0 OR reserved_delta <> 0)
);
CREATE INDEX stock_movement_trace ON stock_movement (factory_id, lot_id, recorded_at DESC, id DESC);

CREATE TABLE lot_state_event (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    lot_id uuid NOT NULL,
    previous_state text NOT NULL,
    result_state text NOT NULL,
    document_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (factory_id, id),
    FOREIGN KEY (factory_id, lot_id) REFERENCES stock_lot(factory_id, id)
);

CREATE TABLE incoming_inspection (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('IQC-' || nextval('document_number')),
    lot_id uuid NOT NULL,
    material_id uuid NOT NULL,
    receipt_line_id uuid NOT NULL,
    spec_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    released bigint,
    isolated bigint,
    evidence text,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PENDING', 'APPROVED', 'CANCELLED')),
    version bigint NOT NULL DEFAULT 1,
    submitted_by uuid,
    decided_by uuid,
    decision_reason text,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    UNIQUE (factory_id, lot_id),
    FOREIGN KEY (factory_id, lot_id, material_id, receipt_line_id)
        REFERENCES stock_lot(factory_id, id, material_id, receipt_line_id),
    FOREIGN KEY (factory_id, spec_id, material_id) REFERENCES inspection_spec(factory_id, id, material_id),
    FOREIGN KEY (factory_id, submitted_by) REFERENCES factory_membership(factory_id, account_id),
    FOREIGN KEY (factory_id, decided_by) REFERENCES factory_membership(factory_id, account_id),
    CHECK (submitted_by IS DISTINCT FROM decided_by OR decided_by IS NULL),
    CHECK ((released IS NULL AND isolated IS NULL) OR
        (released IS NOT NULL AND isolated IS NOT NULL AND released >= 0
            AND released <= quantity AND isolated = quantity - released))
);

CREATE TABLE stock_transfer (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('TR-' || nextval('document_number')),
    lot_id uuid NOT NULL,
    source_id uuid NOT NULL,
    destination_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    origin_id uuid,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    UNIQUE (factory_id, origin_id),
    FOREIGN KEY (factory_id, origin_id) REFERENCES stock_transfer(factory_id, id),
    FOREIGN KEY (factory_id, lot_id) REFERENCES stock_lot(factory_id, id),
    FOREIGN KEY (factory_id, source_id) REFERENCES stock_location(factory_id, id),
    FOREIGN KEY (factory_id, destination_id) REFERENCES stock_location(factory_id, id),
    CHECK (source_id <> destination_id)
);

CREATE TABLE stock_count (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    number text NOT NULL DEFAULT ('CT-' || nextval('document_number')),
    lot_id uuid NOT NULL,
    location_id uuid NOT NULL,
    balance_version bigint NOT NULL,
    observed bigint NOT NULL CHECK (observed >= 0),
    baseline bigint NOT NULL CHECK (baseline >= 0),
    submitted_by uuid NOT NULL,
    decided_by uuid,
    state text NOT NULL CHECK (state IN ('PENDING', 'APPROVED', 'RETURNED', 'SURPLUS')),
    version bigint NOT NULL DEFAULT 1,
    decision_reason text,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, number),
    FOREIGN KEY (factory_id, lot_id, location_id) REFERENCES stock_balance(factory_id, lot_id, location_id),
    FOREIGN KEY (factory_id, submitted_by) REFERENCES factory_membership(factory_id, account_id),
    FOREIGN KEY (factory_id, decided_by) REFERENCES factory_membership(factory_id, account_id),
    CHECK (submitted_by IS DISTINCT FROM decided_by)
);

CREATE TABLE stock_reservation (
    factory_id uuid NOT NULL,
    id uuid NOT NULL,
    lot_id uuid NOT NULL,
    location_id uuid NOT NULL,
    demand_id uuid NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (factory_id, id),
    FOREIGN KEY (factory_id, lot_id, location_id) REFERENCES stock_balance(factory_id, lot_id, location_id)
);

CREATE TABLE command_receipt (
    factory_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    command text NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash text NOT NULL,
    result_id uuid,
    result_version bigint,
    PRIMARY KEY (factory_id, actor_id, command, idempotency_key),
    FOREIGN KEY (factory_id, actor_id) REFERENCES factory_membership(factory_id, account_id)
);

GRANT USAGE ON SEQUENCE document_number TO manulattice_app;
GRANT INSERT, UPDATE ON supplier TO manulattice_app;
GRANT SELECT, INSERT, UPDATE ON material, stock_warehouse, stock_location, inspection_spec, purchase_application,
    purchase_order, purchase_order_line, goods_receipt, stock_lot, stock_balance, incoming_inspection,
    stock_count, command_receipt TO manulattice_app;
GRANT SELECT, INSERT, DELETE ON purchase_application_line TO manulattice_app;
GRANT SELECT, INSERT ON goods_receipt_line, stock_movement, lot_state_event,
    stock_transfer, stock_reservation TO manulattice_app;
