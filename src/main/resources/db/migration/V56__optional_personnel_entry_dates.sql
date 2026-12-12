ALTER TABLE tna.employee_personal_entry
    ALTER COLUMN effective_from DROP NOT NULL,
    ADD CONSTRAINT personal_entry_end_date_range CHECK (
        effective_to IS NULL OR effective_to BETWEEN DATE '0001-01-01' AND DATE '9999-12-31');
