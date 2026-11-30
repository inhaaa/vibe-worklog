ALTER TABLE tna.role_grant DROP CONSTRAINT role_grant_supported_role;
ALTER TABLE tna.role_grant ADD CONSTRAINT role_grant_supported_role
    CHECK (role IN ('EMPLOYEE','APPROVER','ATTENDANCE_ADMIN','COMPANY_REPRESENTATIVE','PAYROLL_REVIEWER'));

CREATE TABLE tna.payroll_handoff (
    tenant_id uuid NOT NULL,
    id uuid NOT NULL,
    month_start date NOT NULL CHECK (extract(day FROM month_start)=1),
    revision bigint NOT NULL CHECK (revision>0),
    closure_version bigint NOT NULL CHECK (closure_version>0 AND closure_version%2=1),
    published_by uuid NOT NULL,
    publisher_name varchar(120) NOT NULL CHECK (btrim(publisher_name)<>''),
    published_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (tenant_id,id),
    UNIQUE (tenant_id,month_start,revision),
    UNIQUE (tenant_id,month_start,closure_version),
    FOREIGN KEY (tenant_id,month_start,closure_version)
        REFERENCES tna.attendance_month_closure(tenant_id,month_start,version),
    FOREIGN KEY (tenant_id,published_by) REFERENCES tna.tenant_account(tenant_id,id)
);

CREATE TABLE tna.payroll_handoff_exit (
    tenant_id uuid NOT NULL,
    handoff_id uuid NOT NULL,
    employee_id uuid NOT NULL,
    settlement_id uuid NOT NULL,
    left_on date NOT NULL,
    PRIMARY KEY (tenant_id,handoff_id,employee_id),
    FOREIGN KEY (tenant_id,handoff_id) REFERENCES tna.payroll_handoff(tenant_id,id),
    FOREIGN KEY (tenant_id,settlement_id,employee_id,left_on)
        REFERENCES tna.leave_exit_settlement(tenant_id,id,employee_id,left_on)
);

CREATE TABLE tna.payroll_handoff_ack (
    tenant_id uuid NOT NULL,
    handoff_id uuid NOT NULL,
    received_by uuid NOT NULL,
    receiver_name varchar(120) NOT NULL CHECK (btrim(receiver_name)<>''),
    received_at timestamptz(3) NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (tenant_id,handoff_id),
    FOREIGN KEY (tenant_id,handoff_id) REFERENCES tna.payroll_handoff(tenant_id,id),
    FOREIGN KEY (tenant_id,received_by) REFERENCES tna.tenant_account(tenant_id,id)
);

ALTER TABLE tna.payroll_handoff ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.payroll_handoff FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.payroll_handoff TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

ALTER TABLE tna.payroll_handoff_exit ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.payroll_handoff_exit FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.payroll_handoff_exit TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

ALTER TABLE tna.payroll_handoff_ack ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.payroll_handoff_ack FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.payroll_handoff_ack TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

REVOKE ALL ON tna.payroll_handoff,tna.payroll_handoff_exit,tna.payroll_handoff_ack FROM PUBLIC;
GRANT SELECT,INSERT ON tna.payroll_handoff,tna.payroll_handoff_exit,tna.payroll_handoff_ack TO tna_app;
