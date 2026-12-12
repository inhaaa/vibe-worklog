CREATE TABLE tna.legal_entity (
    tenant_id uuid PRIMARY KEY REFERENCES platform.tenant_registry(id),
    name varchar(120) NOT NULL CHECK (name=btrim(name) AND name<>''),
    code varchar(40) CHECK (code IS NULL OR (code=btrim(code) AND code<>'')),
    version bigint NOT NULL DEFAULT 0 CHECK (version>=0),
    created_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    created_by uuid NOT NULL,
    updated_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    updated_by uuid NOT NULL,
    FOREIGN KEY (tenant_id,created_by) REFERENCES tna.tenant_account(tenant_id,id),
    FOREIGN KEY (tenant_id,updated_by) REFERENCES tna.tenant_account(tenant_id,id)
);

CREATE TABLE tna.job_definition (
    tenant_id uuid NOT NULL REFERENCES platform.tenant_registry(id),
    id uuid NOT NULL,
    code varchar(40) NOT NULL CHECK (code ~ '^[A-Z0-9_-]{1,40}$'),
    name varchar(120) NOT NULL CHECK (name=btrim(name) AND name<>''),
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0 CHECK (version>=0),
    created_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    created_by uuid NOT NULL,
    updated_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    updated_by uuid NOT NULL,
    PRIMARY KEY (tenant_id,id),
    UNIQUE (tenant_id,code),
    FOREIGN KEY (tenant_id,created_by) REFERENCES tna.tenant_account(tenant_id,id),
    FOREIGN KEY (tenant_id,updated_by) REFERENCES tna.tenant_account(tenant_id,id)
);

ALTER TABLE tna.employee_personnel ADD COLUMN job_id uuid;
ALTER TABLE tna.employee_personnel ADD CONSTRAINT employee_personnel_job_fk
    FOREIGN KEY (tenant_id,job_id) REFERENCES tna.job_definition(tenant_id,id);
ALTER TABLE tna.employee_personnel ADD CONSTRAINT employee_personnel_assigned_job_has_name
    CHECK (job_id IS NULL OR job_name IS NOT NULL);

ALTER TABLE tna.legal_entity ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.legal_entity FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.legal_entity TO tna_app
    USING (tenant_id = nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id',true),'')::uuid);

ALTER TABLE tna.job_definition ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.job_definition FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.job_definition TO tna_app
    USING (tenant_id = nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id',true),'')::uuid);

REVOKE ALL ON tna.legal_entity,tna.job_definition FROM PUBLIC;
GRANT SELECT,INSERT ON tna.legal_entity,tna.job_definition TO tna_app;
GRANT UPDATE (name,code,version,updated_at,updated_by) ON tna.legal_entity TO tna_app;
GRANT UPDATE (name,active,version,updated_at,updated_by) ON tna.job_definition TO tna_app;
GRANT UPDATE (job_id) ON tna.employee_personnel TO tna_app;
