ALTER TABLE tna.employee_personal_entry
    ADD COLUMN replaces_id uuid,
    ADD COLUMN deleted boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT personal_entry_scope UNIQUE (tenant_id,employee_id,kind,id),
    ADD CONSTRAINT personal_entry_predecessor FOREIGN KEY (tenant_id,employee_id,kind,replaces_id)
        REFERENCES tna.employee_personal_entry (tenant_id,employee_id,kind,id),
    ADD CONSTRAINT personal_entry_revision_valid CHECK (
        (replaces_id IS NULL OR replaces_id<>id) AND (NOT deleted OR replaces_id IS NOT NULL));

CREATE UNIQUE INDEX employee_personal_entry_replaced_once
    ON tna.employee_personal_entry (tenant_id,replaces_id) WHERE replaces_id IS NOT NULL;

-- A cancelled future assignment keeps its original ID and becomes an empty effective range.
ALTER TABLE tna.employee_assignment DROP CONSTRAINT assignment_dates_valid,
    ADD CONSTRAINT assignment_dates_valid CHECK (valid_to IS NULL OR valid_to >= valid_from);
