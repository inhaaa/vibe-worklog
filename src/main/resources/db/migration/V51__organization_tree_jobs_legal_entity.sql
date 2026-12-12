-- Sibling order for the organization tree sheet. Existing rows keep code order through the shared 0 value.
ALTER TABLE tna.organization
    ADD COLUMN sort_order integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT organization_sort_order_range CHECK (sort_order BETWEEN 0 AND 999999);
GRANT UPDATE (sort_order) ON tna.organization TO tna_app;

CREATE TABLE tna.job (
    tenant_id uuid NOT NULL REFERENCES platform.tenant_registry (id),
    id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(120) NOT NULL,
    sort_order integer NOT NULL DEFAULT 0,
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by uuid NOT NULL,
    updated_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by uuid NOT NULL,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, code),
    FOREIGN KEY (tenant_id, created_by) REFERENCES tna.tenant_account (tenant_id, id),
    FOREIGN KEY (tenant_id, updated_by) REFERENCES tna.tenant_account (tenant_id, id),
    CONSTRAINT job_code_not_blank CHECK (code = btrim(code) AND code <> ''),
    CONSTRAINT job_name_not_blank CHECK (name = btrim(name) AND name <> ''),
    CONSTRAINT job_sort_order_range CHECK (sort_order BETWEEN 0 AND 999999),
    CONSTRAINT job_version_nonnegative CHECK (version >= 0)
);

-- One representative legal entity per customer company.
CREATE TABLE tna.legal_entity (
    tenant_id uuid PRIMARY KEY REFERENCES platform.tenant_registry (id),
    name varchar(120) NOT NULL,
    business_number varchar(12),
    representative_name varchar(60),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by uuid NOT NULL,
    updated_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by uuid NOT NULL,
    FOREIGN KEY (tenant_id, created_by) REFERENCES tna.tenant_account (tenant_id, id),
    FOREIGN KEY (tenant_id, updated_by) REFERENCES tna.tenant_account (tenant_id, id),
    CONSTRAINT legal_entity_name_not_blank CHECK (name = btrim(name) AND name <> ''),
    CONSTRAINT legal_entity_business_number_format CHECK (business_number IS NULL OR business_number ~ '^[0-9]{3}-[0-9]{2}-[0-9]{5}$'),
    CONSTRAINT legal_entity_representative_not_blank CHECK (representative_name IS NULL OR (representative_name = btrim(representative_name) AND representative_name <> '')),
    CONSTRAINT legal_entity_version_nonnegative CHECK (version >= 0)
);

ALTER TABLE tna.job ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.job FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.job TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

ALTER TABLE tna.legal_entity ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.legal_entity FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.legal_entity TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

REVOKE ALL ON tna.job, tna.legal_entity FROM PUBLIC;
GRANT SELECT, INSERT ON tna.job, tna.legal_entity TO tna_app;
GRANT UPDATE (name, sort_order, active, version, updated_at, updated_by) ON tna.job TO tna_app;
GRANT UPDATE (name, business_number, representative_name, version, updated_at, updated_by) ON tna.legal_entity TO tna_app;
