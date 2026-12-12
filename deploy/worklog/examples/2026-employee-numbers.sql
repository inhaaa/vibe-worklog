-- One-off public fixture update. Run via psql -X -v ON_ERROR_STOP=1 as tna_migration or postgres.
-- Deploy the compatible login first. Rehearse twice on the independent backup restore.
BEGIN;
SET LOCAL ROLE tna_migration;
SET LOCAL lock_timeout = '8s';
SET LOCAL statement_timeout = '30s';
SET LOCAL app.tenant_id = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd';

DO $renumber$
DECLARE
    tenant constant uuid := 'dddddddd-dddd-4ddd-8ddd-dddddddddddd';
    actor constant uuid := 'dddddddd-dddd-4ddd-8ddd-ddddddddddd2';
    marker constant uuid := md5('worklog-demo-2026:employee-numbers')::uuid;
    previous jsonb;
    planned jsonb;
    old_format boolean;
    changed integer;
BEGIN
    IF current_database() NOT IN ('worklog_demo', 'worklog_demo_numbers_20261212')
       OR current_user <> 'tna_migration' OR session_user NOT IN ('tna_migration','postgres')
       OR EXISTS (SELECT FROM pg_roles WHERE rolname = current_user AND (rolsuper OR rolbypassrls))
       OR EXISTS (SELECT FROM unnest(ARRAY['platform.tenant_registry','tna.employee',
                   'tna.tenant_account','tna.org_audit_event']) t(name)
                  WHERE NOT row_security_active(name::regclass))
       OR NOT EXISTS (SELECT FROM platform.tenant_registry
                      WHERE id=tenant AND company_code='TNA-LOCAL-DEMO' AND active) THEN
        RAISE EXCEPTION '공개 데모 DB·역할·RLS·테넌트 확인 실패';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended(tenant::text,0));
    IF NOT EXISTS (SELECT FROM tna.org_audit_event WHERE tenant_id=tenant
                   AND command_id=md5('worklog-demo-2026:import')::uuid AND actor_account_id=actor
                   AND action='PUBLIC_DEMO_2026_IMPORT' AND target_id=tenant
                   AND after_state @> '{"synthetic":true,"employees":100}') THEN
        RAISE EXCEPTION '2026년 합성 사원 적재 표식 누락';
    END IF;

    -- Use immutable fixture IDs, never a prefix search on the employee number.
    WITH shared(employee_id,account_id,old_no,new_no) AS (VALUES
        ('dddddddd-dddd-4ddd-8ddd-ddddddddddd1'::uuid,actor,'99999','20260004'),
        ('dddddddd-dddd-4ddd-8ddd-dddddddd0201','dddddddd-dddd-4ddd-8ddd-dddddddd0211','26001','20260001'),
        ('dddddddd-dddd-4ddd-8ddd-dddddddd0202','dddddddd-dddd-4ddd-8ddd-dddddddd0212','26002','20260002'),
        ('dddddddd-dddd-4ddd-8ddd-dddddddd0203','dddddddd-dddd-4ddd-8ddd-dddddddd0213','26003','20260003'),
        ('dddddddd-dddd-4ddd-8ddd-dddddddd0204','dddddddd-dddd-4ddd-8ddd-dddddddd0214','25001','20250001')
    ), staff AS (
        SELECT n, md5('worklog-demo-2026:employee:'||n)::uuid AS employee_id,
               CASE WHEN n%8=0 THEN '2026' ELSE '2025' END AS joined_year
        FROM generate_series(1,100) n
    ), numbers AS (
        SELECT employee_id,0 AS n,old_no,new_no
        FROM shared s JOIN tna.tenant_account a USING (employee_id)
        WHERE a.tenant_id=tenant AND a.id=s.account_id AND a.active AND a.credential_set
        UNION ALL
        SELECT employee_id,n,
            CASE n%3 WHEN 0 THEN right(joined_year,2)||lpad((15+n/3)::text,3,'0')
                     WHEN 2 THEN joined_year||lpad((100+n)::text,4,'0') END,
            joined_year||lpad((CASE WHEN n%3=2 THEN 100+n
                ELSE (CASE joined_year WHEN '2026' THEN 4 ELSE 1 END)
                     + count(*) FILTER (WHERE n%3<>2) OVER (PARTITION BY joined_year ORDER BY n)
                END)::text,4,'0')
        FROM staff
    ), locked AS (
        SELECT e.id,e.employee_no,s.new_no,
               CASE WHEN s.old_no IS NOT NULL THEN e.employee_no=s.old_no
                    ELSE e.employee_no ~ ('^WL-[A-Z]+-'||lpad(s.n::text,3,'0')||'$') END AS original
        FROM tna.employee e JOIN numbers s ON s.employee_id=e.id
        WHERE e.tenant_id=tenant AND e.active AND NOT e.appointment_cancelled
          AND to_char(e.joined_on,'YYYY')=left(s.new_no,4)
          AND (s.n=0 OR e.created_by=actor)
        FOR UPDATE OF e
    )
    SELECT jsonb_object_agg(id,employee_no),jsonb_object_agg(id,new_no),bool_and(original)
    INTO previous,planned,old_format FROM locked
    HAVING count(*)=105 AND count(DISTINCT new_no)=105;

    IF planned IS NULL THEN
        RAISE EXCEPTION '체험 계정 5명·합성 사원 100명의 UUID·입사연도·사번 확인 실패';
    END IF;
    IF EXISTS (SELECT FROM tna.org_audit_event WHERE tenant_id=tenant AND command_id=marker) THEN
        IF previous <> planned OR NOT EXISTS (
            SELECT FROM tna.org_audit_event WHERE tenant_id=tenant AND command_id=marker
            AND action='PUBLIC_DEMO_EMPLOYEE_NUMBERS' AND actor_account_id=actor AND target_id=tenant
            AND after_state=planned) THEN
            RAISE EXCEPTION '이전 사번 정비 이력과 현재 가상 사번 불일치';
        END IF;
        RAISE NOTICE 'DEMO_NUMBERS verified=105 updated=0';
        RETURN;
    END IF;
    IF NOT old_format OR EXISTS (
        SELECT FROM jsonb_each_text(planned) p JOIN tna.employee e ON e.employee_no=p.value
        WHERE e.tenant_id=tenant AND e.id<>p.key::uuid) THEN
        RAISE EXCEPTION '가상 사원 원본 사번 불일치 또는 신규 사번 충돌';
    END IF;
    UPDATE tna.employee e SET employee_no=p.value,version=e.version+1,updated_at=CURRENT_TIMESTAMP,updated_by=actor
    FROM jsonb_each_text(planned) p
    WHERE e.tenant_id=tenant AND e.id=p.key::uuid AND e.employee_no<>p.value;
    GET DIAGNOSTICS changed = ROW_COUNT;
    IF changed<>72 OR (SELECT count(*) FROM jsonb_each_text(planned) p JOIN tna.employee e ON e.id=p.key::uuid
                       WHERE e.tenant_id=tenant AND e.employee_no=p.value)<>105 THEN
        RAISE EXCEPTION '가상 사번 변경 건수 또는 사원별 결과 불일치';
    END IF;
    INSERT INTO tna.org_audit_event(tenant_id,id,command_id,actor_account_id,action,target_kind,target_id,
        input_hash,reason,before_state,after_state,request_trace_id)
    VALUES (tenant,marker,marker,actor,'PUBLIC_DEMO_EMPLOYEE_NUMBERS','TENANT',tenant,
        encode(sha256(convert_to(planned::text,'UTF8')),'hex'),'공개 데모 합성 사번의 입사연도별 8자리 통일',
        previous,planned,marker);
    RAISE NOTICE 'DEMO_NUMBERS verified=105 updated=%', changed;
END
$renumber$;
COMMIT;
