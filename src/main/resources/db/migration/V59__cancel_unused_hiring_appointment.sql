ALTER TABLE tna.employee ADD COLUMN appointment_cancelled boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT employee_cancelled_appointment_inactive CHECK (NOT appointment_cancelled OR NOT active);
GRANT UPDATE (appointment_cancelled) ON tna.employee TO tna_app;

-- Preserve assignment IDs and audit history while removing the cancelled periods from effective schedules.
ALTER TABLE tna.schedule_assignment DROP CONSTRAINT schedule_assignment_dates_valid,
    ADD CONSTRAINT schedule_assignment_dates_valid CHECK (valid_to IS NULL OR valid_to >= valid_from);

CREATE OR REPLACE VIEW tna.effective_schedule_assignment WITH (security_invoker=true) AS
SELECT a.tenant_id,a.id,a.employee_id,a.schedule_version_id,a.valid_from,a.valid_to,
       a.reason,a.version,a.created_at,a.created_by,a.updated_at,a.updated_by,a.work_group_id
FROM tna.schedule_assignment a
WHERE a.work_group_id IS NULL AND a.valid_to IS DISTINCT FROM a.valid_from
UNION ALL
SELECT a.tenant_id,a.id,a.employee_id,r.schedule_version_id,
       greatest(a.valid_from,r.valid_from),least(a.valid_to,r.valid_to),
       a.reason,a.version,a.created_at,a.created_by,a.updated_at,a.updated_by,a.work_group_id
FROM tna.schedule_assignment a
JOIN tna.work_group_revision_period r ON r.tenant_id=a.tenant_id AND r.group_id=a.work_group_id
    AND (a.valid_to IS NULL OR r.valid_from<a.valid_to)
    AND (r.valid_to IS NULL OR a.valid_from<r.valid_to)
WHERE a.valid_to IS DISTINCT FROM a.valid_from;
