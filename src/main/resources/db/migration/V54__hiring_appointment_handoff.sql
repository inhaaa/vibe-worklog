ALTER TABLE tna.employee_onboarding
    ADD COLUMN reserved_employee_no varchar(5),
    ADD CHECK (reserved_employee_no IS NULL OR
        (state='PLANNED' AND reserved_employee_no ~ '^[0-9]{5}$' AND reserved_employee_no <> '99999'));

CREATE UNIQUE INDEX employee_onboarding_reservation
    ON tna.employee_onboarding(tenant_id,reserved_employee_no) WHERE reserved_employee_no IS NOT NULL;

GRANT UPDATE (reserved_employee_no) ON tna.employee_onboarding TO tna_app;
