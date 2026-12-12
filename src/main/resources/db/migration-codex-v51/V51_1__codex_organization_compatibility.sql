-- Convert only the previously applied Codex V51 layout before applying the shared chart migration.
ALTER TABLE tna.organization
    ADD COLUMN sort_order integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT organization_sort_order_range CHECK (sort_order BETWEEN 0 AND 999999);
GRANT UPDATE (sort_order) ON tna.organization TO tna_app;

ALTER TABLE tna.job_definition RENAME TO job;
ALTER TABLE tna.job
    ADD COLUMN sort_order integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT job_sort_order_range CHECK (sort_order BETWEEN 0 AND 999999),
    DROP CONSTRAINT job_definition_code_check,
    ADD CONSTRAINT job_code_not_blank CHECK (code = btrim(code) AND code <> '');
ALTER POLICY tenant_isolation ON tna.job TO tna_app,tna_migration;
GRANT UPDATE (sort_order) ON tna.job TO tna_app;

ALTER TABLE tna.legal_entity
    ADD COLUMN business_number varchar(12),
    ADD COLUMN representative_name varchar(60),
    ADD CONSTRAINT legal_entity_business_number_format CHECK (business_number IS NULL OR business_number ~ '^[0-9]{3}-[0-9]{2}-[0-9]{5}$'),
    ADD CONSTRAINT legal_entity_representative_not_blank CHECK (representative_name IS NULL OR (representative_name = btrim(representative_name) AND representative_name <> ''));
ALTER POLICY tenant_isolation ON tna.legal_entity TO tna_app,tna_migration;
REVOKE UPDATE (code) ON tna.legal_entity FROM tna_app;
GRANT UPDATE (business_number,representative_name) ON tna.legal_entity TO tna_app;

-- Retain the historical job reference and its FK while the current editor writes job_name.
ALTER TABLE tna.employee_personnel RENAME COLUMN job_id TO legacy_job_id;
ALTER TABLE tna.employee_personnel DROP CONSTRAINT employee_personnel_assigned_job_has_name;
REVOKE UPDATE (legacy_job_id) ON tna.employee_personnel FROM tna_app;
