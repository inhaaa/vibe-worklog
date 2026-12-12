ALTER TABLE tna.employee_personal_entry
    ADD COLUMN family_name varchar(120),
    ADD COLUMN family_birth_date date,
    ADD COLUMN education_level varchar(20),
    ADD COLUMN major varchar(120),
    ADD COLUMN education_status varchar(20),
    ADD CONSTRAINT personal_entry_family_details CHECK (
        (family_name IS NULL AND family_birth_date IS NULL)
        OR (kind='FAMILY' AND family_name IS NOT NULL AND btrim(family_name)<>''
            AND (family_birth_date IS NULL
                OR family_birth_date BETWEEN DATE '0001-01-01' AND DATE '9999-12-31'))),
    ADD CONSTRAINT personal_entry_education_details CHECK (
        kind='EDUCATION' OR (education_level IS NULL AND major IS NULL AND education_status IS NULL)),
    ADD CONSTRAINT personal_entry_education_level CHECK (
        education_level IN ('HIGH_SCHOOL','ASSOCIATE','BACHELOR','MASTER','DOCTORATE','OTHER')),
    ADD CONSTRAINT personal_entry_education_status CHECK (
        education_status IN ('ENROLLED','GRADUATED','EXPECTED','ON_LEAVE','WITHDRAWN','COMPLETED'));
