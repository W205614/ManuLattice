CREATE TABLE factory (
    id uuid PRIMARY KEY,
    code text NOT NULL UNIQUE CHECK (code ~ '^[a-z][a-z0-9-]{1,31}$'),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    time_zone text NOT NULL
);

CREATE TABLE supplier (
    factory_id uuid NOT NULL REFERENCES factory(id),
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    PRIMARY KEY (factory_id, id),
    UNIQUE (factory_id, code)
);

CREATE TABLE account (
    id uuid PRIMARY KEY,
    username text NOT NULL UNIQUE CHECK (username ~ '^[a-z][a-z0-9_.-]{2,63}$'),
    password_hash text NOT NULL,
    active boolean NOT NULL DEFAULT true,
    subject_type text NOT NULL CHECK (subject_type IN ('INTERNAL', 'SUPPLIER')),
    UNIQUE (id, subject_type)
);

CREATE TABLE factory_membership (
    factory_id uuid NOT NULL REFERENCES factory(id),
    account_id uuid NOT NULL,
    subject_type text NOT NULL,
    supplier_id uuid,
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
    PRIMARY KEY (factory_id, account_id),
    UNIQUE (factory_id, account_id, subject_type),
    FOREIGN KEY (account_id, subject_type) REFERENCES account(id, subject_type),
    FOREIGN KEY (factory_id, supplier_id) REFERENCES supplier(factory_id, id),
    CHECK ((subject_type = 'SUPPLIER') = (supplier_id IS NOT NULL))
);

CREATE INDEX memberships_by_account ON factory_membership (account_id, factory_id);

CREATE TABLE identity_role (
    code text PRIMARY KEY,
    subject_type text NOT NULL,
    UNIQUE (code, subject_type)
);

INSERT INTO identity_role VALUES
    ('IDENTITY_ADMIN', 'INTERNAL'),
    ('SALES', 'INTERNAL'),
    ('PLANNER', 'INTERNAL'),
    ('PURCHASER', 'INTERNAL'),
    ('PURCHASE_APPROVER', 'INTERNAL'),
    ('WAREHOUSE', 'INTERNAL'),
    ('INVENTORY_APPROVER', 'INTERNAL'),
    ('OPERATOR', 'INTERNAL'),
    ('QUALITY_INSPECTOR', 'INTERNAL'),
    ('QUALITY_APPROVER', 'INTERNAL'),
    ('MAINTENANCE', 'INTERNAL'),
    ('ANALYST', 'INTERNAL'),
    ('INVESTIGATOR', 'INTERNAL'),
    ('SUPPLIER', 'SUPPLIER');

CREATE TABLE membership_role (
    factory_id uuid NOT NULL,
    account_id uuid NOT NULL,
    subject_type text NOT NULL,
    role_code text NOT NULL,
    PRIMARY KEY (factory_id, account_id, role_code),
    FOREIGN KEY (factory_id, account_id, subject_type)
        REFERENCES factory_membership(factory_id, account_id, subject_type),
    FOREIGN KEY (role_code, subject_type) REFERENCES identity_role(code, subject_type)
);

CREATE TABLE audit_event (
    id uuid PRIMARY KEY,
    factory_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    action text NOT NULL,
    object_id uuid NOT NULL,
    object_version bigint NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    request_id uuid NOT NULL,
    summary jsonb NOT NULL,
    FOREIGN KEY (factory_id, actor_id) REFERENCES factory_membership(factory_id, account_id)
);

CREATE INDEX audit_events_by_factory ON audit_event (factory_id, occurred_at DESC, id DESC);

CREATE TABLE installation (
    factory_id uuid PRIMARY KEY REFERENCES factory(id),
    administrator_id uuid NOT NULL UNIQUE,
    FOREIGN KEY (factory_id, administrator_id) REFERENCES factory_membership(factory_id, account_id)
);

GRANT USAGE ON SCHEMA app TO manulattice_app;
GRANT SELECT ON factory, supplier, identity_role, flyway_schema_history TO manulattice_app;
GRANT SELECT, INSERT ON account, audit_event TO manulattice_app;
GRANT UPDATE (active) ON account TO manulattice_app;
GRANT SELECT, INSERT ON factory_membership TO manulattice_app;
GRANT UPDATE (active, version) ON factory_membership TO manulattice_app;
GRANT SELECT, INSERT, DELETE ON membership_role TO manulattice_app;
