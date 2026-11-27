-- 사외 근무(외근·출장·재택) (설계 2026-11-27-outside-work-design.md §2·§3·§6)
ALTER TABLE tna.request_form DROP CONSTRAINT request_form_kind_check,
    ADD CONSTRAINT request_form_kind_check CHECK (kind IN
        ('LEAVE_DAY','CANCEL_LEAVE','ATTENDANCE_CORRECTION','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK'));

-- 사외 근무 종류는 사외 근무 신청에만 둔다. 취소 신청은 원신청의 종류를 본다. 기간은 하루 이상 31일 이하다.
ALTER TABLE tna.approval_request DROP CONSTRAINT approval_request_kind_valid,
    ADD CONSTRAINT approval_request_kind_valid CHECK (kind IN
        ('LEAVE_DAY','CANCEL_LEAVE','ATTENDANCE_CORRECTION','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')),
    DROP CONSTRAINT request_policy_required,
    ADD CONSTRAINT request_policy_required CHECK
        ((kind IN ('OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')) = (attendance_type_version_id IS NULL)),
    ADD COLUMN outside_work_kind varchar(20),
    ADD CONSTRAINT outside_work_kind_valid CHECK ((kind='OUTSIDE_WORK') = (outside_work_kind IS NOT NULL)
        AND (outside_work_kind IS NULL OR outside_work_kind IN ('FIELD','BUSINESS_TRIP','REMOTE'))),
    ADD CONSTRAINT outside_work_request_shape CHECK (kind NOT IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK') OR
        (to_date-from_date<=30 AND NOT exceptional AND leave_bucket_id IS NULL AND form_version_id IS NOT NULL
         AND (kind='CANCEL_OUTSIDE_WORK')=(original_request_id IS NOT NULL)));

CREATE UNIQUE INDEX outside_work_cancel_pending ON tna.approval_request(tenant_id,original_request_id)
    WHERE kind='CANCEL_OUTSIDE_WORK' AND status='PENDING';

ALTER TABLE tna.request_effect DROP CONSTRAINT request_effect_kind_valid,
    ADD CONSTRAINT request_effect_kind_valid CHECK (effect_kind IN
        ('LEAVE','CORRECTION','CANCEL','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK'));

-- 허용망 기록(IP)은 허용망 ID를, 사외 기록(OUTSIDE)은 같은 사원의 근거 신청을 남긴다. 접속 IP는 두 출처 모두 지금처럼 남긴다.
ALTER TABLE tna.attendance_event
    ALTER COLUMN network_id DROP NOT NULL,
    ADD COLUMN outside_request_id uuid,
    DROP CONSTRAINT attendance_event_source_valid,
    ADD CONSTRAINT attendance_event_source_valid CHECK (
        (source='IP' AND network_id IS NOT NULL AND outside_request_id IS NULL)
        OR (source='OUTSIDE' AND network_id IS NULL AND outside_request_id IS NOT NULL)),
    ADD CONSTRAINT attendance_event_outside_request FOREIGN KEY (tenant_id,outside_request_id,employee_id)
        REFERENCES tna.approval_request (tenant_id,id,target_employee_id);

-- CALC-4: 승인된 출장일의 소정근로 인정. V48 전에는 출장 신청이 없으므로 기존 결과를 재계산 대상으로 표시하지 않는다.
ALTER TABLE tna.calculation_run DROP CONSTRAINT calculation_run_engine_status_valid,
    ADD CONSTRAINT calculation_run_engine_status_valid
        CHECK (engine_version IN ('CALC-1','CALC-2','CALC-3','CALC-4') AND status IN ('RUNNING','COMPLETED','FAILED'));
ALTER TABLE tna.day_result DROP CONSTRAINT day_result_fingerprint_rule_valid,
    ADD CONSTRAINT day_result_fingerprint_rule_valid
        CHECK (source_fingerprint ~ '^[0-9a-f]{64}$' AND rule_version IN ('CALC-1','CALC-2','CALC-3','CALC-4'));

-- 회사가 이미 쓰는 코드(E01·E02 포함)는 그대로 두고 OW1, OW2…를 쓴다(V25 연장근무와 같은 방식).
CREATE FUNCTION tna.provision_outside_work_forms(company uuid) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
DECLARE previous_tenant text := current_setting('app.tenant_id',true);
        entry record; form_id uuid; candidate text; suffix integer;
BEGIN
    PERFORM set_config('app.tenant_id',company::text,true);
    FOR entry IN SELECT * FROM (VALUES ('E01','OUTSIDE_WORK','사외 근무 신청서'),
                                       ('E02','CANCEL_OUTSIDE_WORK','사외 근무 취소 신청서')) f(code,kind,name)
    LOOP
        candidate := entry.code;
        suffix := 0;
        WHILE EXISTS (SELECT 1 FROM tna.request_form WHERE tenant_id=company AND code=candidate) LOOP
            suffix := suffix+1;
            candidate := 'OW'||suffix::text;
        END LOOP;
        form_id := gen_random_uuid();
        INSERT INTO tna.request_form(tenant_id,id,code,kind) VALUES (company,form_id,candidate,entry.kind);
        INSERT INTO tna.request_form_version(tenant_id,id,form_id,revision,effective_from,enabled,name,reason)
        VALUES (company,gen_random_uuid(),form_id,1,DATE '0001-01-01',true,entry.name,'기존 결재선 적용');
    END LOOP;
    PERFORM set_config('app.tenant_id',coalesce(previous_tenant,''),true);
END $$;
REVOKE ALL ON FUNCTION tna.provision_outside_work_forms(uuid) FROM PUBLIC;
CREATE OR REPLACE FUNCTION tna.provision_request_forms() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    PERFORM tna.seed_request_forms(NEW.id);
    PERFORM tna.provision_overtime_forms(NEW.id);
    PERFORM tna.provision_outside_work_forms(NEW.id);
    RETURN NEW;
END $$;
CREATE POLICY outside_work_registry_scan ON platform.tenant_registry FOR SELECT TO tna_migration USING (true);
DO $$ DECLARE company uuid;
BEGIN
    FOR company IN SELECT id FROM platform.tenant_registry LOOP
        PERFORM tna.provision_outside_work_forms(company);
    END LOOP;
END $$;
DROP POLICY outside_work_registry_scan ON platform.tenant_registry;
