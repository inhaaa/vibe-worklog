CREATE TABLE tna.appointment_type_policy (
    tenant_id uuid NOT NULL REFERENCES platform.tenant_registry(id),
    code varchar(20) NOT NULL CHECK (code IN ('HIRE','TRANSFER','JOB_CHANGE')),
    fields jsonb NOT NULL CHECK (jsonb_typeof(fields)='object'),
    version bigint NOT NULL CHECK (version>0),
    updated_by uuid NOT NULL,
    PRIMARY KEY (tenant_id,code),
    FOREIGN KEY (tenant_id,updated_by) REFERENCES tna.tenant_account(tenant_id,id)
);

ALTER TABLE tna.appointment_type_policy ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.appointment_type_policy FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.appointment_type_policy TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);
REVOKE ALL ON tna.appointment_type_policy FROM PUBLIC;
GRANT SELECT,INSERT,UPDATE (fields,version,updated_by) ON tna.appointment_type_policy TO tna_app;

ALTER TABLE tna.employee_onboarding
    ADD COLUMN english_name varchar(120),
    ADD COLUMN hire_type varchar(20) CHECK (hire_type IN ('NEW','EXPERIENCED','TRANSFER')),
    ADD COLUMN group_joined_on date,
    ADD COLUMN recognized_career_months integer CHECK (recognized_career_months BETWEEN 0 AND 1200);
GRANT INSERT (english_name,hire_type,group_joined_on,recognized_career_months),
    UPDATE (english_name,hire_type,group_joined_on,recognized_career_months) ON tna.employee_onboarding TO tna_app;
