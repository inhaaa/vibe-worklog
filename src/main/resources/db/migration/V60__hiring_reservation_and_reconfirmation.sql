ALTER TABLE tna.employee_onboarding
    ADD COLUMN appointment_pending boolean NOT NULL DEFAULT false,
    ADD COLUMN reusable_employee_id uuid,
    ADD COLUMN reusable_details_version bigint NOT NULL DEFAULT 0 CHECK (reusable_details_version >= 0),
    ADD COLUMN confirmed_employee_version bigint NOT NULL DEFAULT 0 CHECK (confirmed_employee_version >= 0),
    ADD FOREIGN KEY (tenant_id,reusable_employee_id) REFERENCES tna.employee(tenant_id,id),
    ADD CHECK (reusable_employee_id IS NULL OR state IN ('PLANNED','WITHDRAWN')),
    ADD CHECK (reusable_employee_id IS NOT NULL OR reusable_details_version=0),
    ADD CHECK (NOT appointment_pending OR (state='PLANNED'
        AND (reserved_employee_no IS NOT NULL OR reusable_employee_id IS NOT NULL)));

CREATE UNIQUE INDEX employee_onboarding_reusable_employee
    ON tna.employee_onboarding(tenant_id,reusable_employee_id) WHERE reusable_employee_id IS NOT NULL;
GRANT UPDATE (appointment_pending,reusable_employee_id,reusable_details_version,confirmed_employee_version) ON tna.employee_onboarding TO tna_app;

CREATE POLICY hiring_reservation_registry_scan ON platform.tenant_registry FOR SELECT TO tna_migration USING (true);
DO $body$
DECLARE company uuid;
BEGIN
    FOR company IN SELECT id FROM platform.tenant_registry LOOP
        PERFORM pg_catalog.set_config('app.tenant_id',company::text,true);
        UPDATE tna.employee_onboarding SET appointment_pending=true
        WHERE tenant_id=company AND state='PLANNED' AND reserved_employee_no IS NOT NULL;

        -- V57 left unused accounts and empty initial periods in place. Preserve their employee ID and number.
        UPDATE tna.employee_onboarding o SET state='PLANNED',appointment_pending=true,
            reusable_employee_id=e.id,reusable_details_version=COALESCE(d.version,0),
            birth_date=p.birth_date,employee_id=NULL,version=o.version+1,
            organization_assignment_id=NULL,schedule_assignment_id=NULL,
            organization_code=NULL,organization_name=NULL,schedule_template_name=NULL,schedule_revision=NULL,
            decided_by=NULL,decided_at=NULL,updated_at=CURRENT_TIMESTAMP
        FROM tna.employee e
        JOIN tna.employee_personnel p ON p.tenant_id=e.tenant_id AND p.employee_id=e.id
        JOIN tna.tenant_account a ON a.tenant_id=e.tenant_id AND a.employee_id=e.id
        LEFT JOIN tna.employee_personal_details d ON d.tenant_id=e.tenant_id AND d.employee_id=e.id
        WHERE o.tenant_id=company AND e.tenant_id=o.tenant_id AND e.id=o.employee_id AND o.state='CONFIRMED'
          AND o.joined_on >= (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Seoul')::date
          AND NOT e.active AND e.appointment_cancelled AND e.version=1 AND p.version=1 AND p.birth_date IS NOT NULL
          AND COALESCE(d.version,0)=CASE WHEN num_nonnulls(o.english_name,o.hire_type,o.group_joined_on,o.recognized_career_months)>0
                                         THEN 1 ELSE 0 END
          AND NOT a.active AND NOT a.credential_set AND a.activation_expires_at IS NULL
          AND a.auth_version=2 AND a.activation_failures=0
          AND EXISTS (SELECT 1 FROM tna.employee_assignment x WHERE x.tenant_id=o.tenant_id
                      AND x.id=o.organization_assignment_id AND x.employee_id=e.id AND x.valid_to=x.valid_from AND x.version=1)
          AND EXISTS (SELECT 1 FROM tna.schedule_assignment x WHERE x.tenant_id=o.tenant_id
                      AND x.id=o.schedule_assignment_id AND x.employee_id=e.id AND x.valid_to=x.valid_from AND x.version=1)
          AND EXISTS (SELECT 1 FROM tna.org_audit_event x WHERE x.tenant_id=o.tenant_id AND x.target_id=o.id
                      AND x.action='ONBOARDING_CANCEL')
          AND NOT EXISTS (SELECT 1 FROM tna.account_token x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id)
          AND NOT EXISTS (SELECT 1 FROM tna.role_grant x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id AND x.role<>'EMPLOYEE')
          AND EXISTS (SELECT 1 FROM tna.role_grant x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id AND x.role='EMPLOYEE' AND x.active)
          AND NOT EXISTS (SELECT 1 FROM tna.employee_personal_entry x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.employee_employment_status x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.organization_head_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.approval_route_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.approval_route_version x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.approver_assignment x WHERE x.tenant_id=e.tenant_id
                          AND (x.employee_id=e.id OR x.approver_employee_id=e.id))
          AND NOT EXISTS (SELECT 1 FROM tna.employee_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                          AND x.valid_to IS DISTINCT FROM x.valid_from)
          AND NOT EXISTS (SELECT 1 FROM tna.schedule_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                          AND x.valid_to IS DISTINCT FROM x.valid_from)
          AND NOT EXISTS (SELECT 1 FROM tna.attendance_event x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.day_input_revision x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.calculation_run x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.employment_rule_assessment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.leave_bucket x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.leave_monthly_review x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.leave_exit_settlement x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
          AND NOT EXISTS (SELECT 1 FROM tna.approval_request x WHERE x.tenant_id=e.tenant_id
                          AND (x.target_employee_id=e.id OR x.current_approver_id=e.id OR x.author_account_id=a.id));
    END LOOP;
    PERFORM pg_catalog.set_config('app.tenant_id','',true);
END
$body$;
DROP POLICY hiring_reservation_registry_scan ON platform.tenant_registry;
