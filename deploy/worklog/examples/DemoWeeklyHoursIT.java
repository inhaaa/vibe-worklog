import static kr.tna.common.auth.LocalDemoLogin.ACCOUNT_ID;
import static kr.tna.common.auth.LocalDemoLogin.TENANT_ID;

import java.util.List;
import java.util.UUID;
import kr.tna.DatabaseFixture;
import kr.tna.TnaApplication;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.tenant.TenantTransactions;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;

/** Standalone integration check. Only a fresh, fixture-owned loopback PostgreSQL container is accepted. */
public final class DemoWeeklyHoursIT {
    public static void main(String[] args) {
        if (System.getProperty("tna.test.jdbc-url") != null || System.getenv("TNA_TEST_JDBC_URL") != null)
            throw new IllegalStateException("별도 Testcontainers DB를 사용하세요.");
        var fixture = DatabaseFixture.start();
        fixture.ownedContainer();
        var admin = new JdbcTemplate(fixture.adminDataSource());
        seed(admin);
        try (var app = SpringApplication.run(TnaApplication.class,
                "--spring.profiles.active=public-demo", "--server.address=127.0.0.1", "--server.port=0",
                "--spring.datasource.url=" + fixture.jdbcUrl(), "--spring.datasource.username=" + DatabaseFixture.APP_USER,
                "--spring.datasource.password=" + DatabaseFixture.APP_PASSWORD, "--tna.auth.url=" + fixture.jdbcUrl(),
                "--tna.auth.username=" + DatabaseFixture.AUTH_USER, "--tna.auth.password=" + DatabaseFixture.AUTH_PASSWORD,
                "--spring.flyway.enabled=false", "--tna.operator.enabled=false", "--tna.daily-batch.enabled=false",
                "--tna.notification-mail.enabled=false")) {
            var importer = new DemoWeeklyHours(app);
            var tx = app.getBean(TenantTransactions.class);
            var all = tx.execute(TENANT_ID, () -> importer.roster(DatabaseFixture.DATABASE_NAME));
            var staff = all.stream().limit(6).toList();
            int requests = 0;
            for (var employee : staff) {
                var first = tx.execute(TENANT_ID, () -> importer.fill(employee));
                if (first == null || first.days() < 40 || first.calculated() != 61)
                    throw new AssertionError("근무 데이터 부족 " + first);
                if (employee.position() == 1 && first.days() != 43)
                    throw new AssertionError("기존 출퇴근일을 제외한 43일 보충 실패 " + first);
                requests += first.requests();
                if (tx.execute(TENANT_ID, () -> importer.fill(employee)) != null)
                    throw new AssertionError("동일 사원 재적재");
            }
            if (requests != 2) throw new AssertionError("두 달의 재택 승인 " + requests);
            tx.execute(TENANT_ID, () -> {
                new JdbcTemplate(app.getBean("dataSource", javax.sql.DataSource.class)).execute("SET LOCAL statement_timeout = '15s'");
                importer.verify(staff);
                return null;
            });
            Long events = admin.queryForObject("""
                    SELECT count(*) FROM tna.attendance_event WHERE tenant_id=? AND source='OUTSIDE'
                    """, Long.class, TENANT_ID);
            if (events == null || events != 4) throw new AssertionError("재택 출퇴근 " + events);
            Long gaps = admin.queryForObject("""
                    SELECT count(*) FROM tna.schedule_assignment
                    WHERE tenant_id=? AND employee_id=? AND (valid_from,valid_to,reason) IN (
                        (DATE '2026-11-01',DATE '2026-11-09','공개 데모 가상 일정'),
                        (DATE '2026-11-09',DATE '2026-12-09','기존 일정'),
                        (DATE '2026-12-09',DATE '2027-01-01','공개 데모 가상 일정'))
                    """, Long.class, TENANT_ID, LocalDemoLogin.EMPLOYEE_ID);
            if (gaps == null || gaps != 3) throw new AssertionError("기존 일정 보존과 빈 구간 배정 실패");
            Long invalid = admin.queryForObject("""
                    SELECT count(*) FROM tna.attendance_event a WHERE a.tenant_id=? AND
                      (a.source='IP') <> EXISTS (SELECT FROM tna.allowed_network n
                        WHERE n.tenant_id=a.tenant_id AND n.network >>= a.validated_ip
                          AND n.valid_from<=a.occurred_at AND (n.valid_to IS NULL OR n.valid_to>a.occurred_at))
                    """, Long.class, TENANT_ID);
            if (invalid == null || invalid != 0) throw new AssertionError("사내외 IP 불일치");
            var preserved = admin.queryForList("""
                    SELECT host(validated_ip) FROM tna.attendance_event WHERE tenant_id=?
                      AND employee_id=md5('worklog-demo-2026:employee:1')::uuid AND assigned_work_date=DATE '2026-11-10'
                    """, String.class, TENANT_ID);
            if (!preserved.equals(List.of("192.0.2.26", "192.0.2.26"))) throw new AssertionError("기존 출퇴근 보존 실패");
            System.out.println("WEEKLY_IT_OK");
        }
    }

    private static void seed(JdbcTemplate db) {
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,'DEMO-WEEK','가상 주간 테스트')",
                TENANT_ID);
        var numbers = List.of("99999", "26001", "26002", "26003", "25001").iterator();
        for (var profile : LocalDemoLogin.personas()) {
            db.update("""
                    INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on)
                    VALUES (?,?,?,'가상 체험 사원',DATE '2026-01-01')
                    """, TENANT_ID, profile.employeeId(), numbers.next());
            db.update("""
                    INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash)
                    VALUES (?,?,?,?,'synthetic-unused')
                    """, TENANT_ID, profile.accountId(), profile.employeeId(), profile.email());
            for (String role : profile.roles()) db.update("""
                    INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)
                    """, TENANT_ID, profile.accountId(), role);
        }
        db.update("""
                INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on)
                SELECT ?,md5('worklog-demo-2026:employee:'||n)::uuid,'S-'||n,'가상 사원 '||n,DATE '2026-01-01'
                FROM generate_series(1,100) n
                """, TENANT_ID);
        db.update("""
                INSERT INTO tna.approver_assignment(tenant_id,id,employee_id,approver_employee_id,valid_from,reason,created_by,updated_by)
                VALUES (?,?,?,?,DATE '2026-01-01','가상 결재',?,?)
                """, TENANT_ID, UUID.randomUUID(), LocalDemoLogin.EMPLOYEE_ID, LocalDemoLogin.APPROVER_EMPLOYEE_ID,
                ACCOUNT_ID, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.org_audit_event(tenant_id,id,command_id,actor_account_id,action,target_kind,target_id,
                    input_hash,reason,before_state,after_state,request_trace_id)
                VALUES (?,?,md5('worklog-demo-2026:import')::uuid,?,'PUBLIC_DEMO_2026_IMPORT','TENANT',?,
                    repeat('0',64),'가상 사원 테스트','null'::jsonb,'{"synthetic":true,"employees":100}'::jsonb,?)
                """, TENANT_ID, UUID.randomUUID(), ACCOUNT_ID, TENANT_ID, UUID.randomUUID());
        UUID template = UUID.randomUUID(), calendar = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by)
                VALUES (?,?,'DEMO','가상 표준',?,?)
                """, TENANT_ID, template, ACCOUNT_ID, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by)
                VALUES (?,md5('worklog-demo-2026:schedule:1')::uuid,?,1,DATE '2026-01-01','가상 일정',?)
                """, TENANT_ID, template, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday,start_time,end_time)
                SELECT ?,md5('worklog-demo-2026:schedule:1')::uuid,d,d<=5,CASE WHEN d<=5 THEN TIME '09:00' END,
                    CASE WHEN d<=5 THEN TIME '18:00' END FROM generate_series(1,7) d
                """, TENANT_ID);
        db.update("""
                INSERT INTO tna.schedule_break(tenant_id,version_id,weekday,sequence,start_time,end_time)
                SELECT ?,md5('worklog-demo-2026:schedule:1')::uuid,d,1,TIME '12:00',TIME '13:00'
                FROM generate_series(1,5) d
                """, TENANT_ID);
        db.update("""
                INSERT INTO tna.schedule_assignment
                    (tenant_id,id,employee_id,schedule_version_id,valid_from,valid_to,reason,created_by,updated_by)
                VALUES (?,?,?,md5('worklog-demo-2026:schedule:1')::uuid,DATE '2026-11-09',DATE '2026-12-09',
                    '기존 일정',?,?)
                """, TENANT_ID, UUID.randomUUID(), LocalDemoLogin.EMPLOYEE_ID, ACCOUNT_ID, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.schedule_assignment
                    (tenant_id,id,employee_id,schedule_version_id,valid_from,valid_to,reason,created_by,updated_by)
                VALUES (?,?,md5('worklog-demo-2026:employee:1')::uuid,md5('worklog-demo-2026:schedule:1')::uuid,
                    DATE '2026-01-01',DATE '2027-01-01','기존 합성 사원 일정',?,?)
                """, TENANT_ID, UUID.randomUUID(), ACCOUNT_ID, ACCOUNT_ID);
        UUID originalNetwork = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,valid_to,reason,created_by)
                VALUES (?,?,'192.0.2.26/32','기존 자료',TIMESTAMPTZ '2026-01-01 00:00+09',
                    TIMESTAMPTZ '2026-12-02 00:00+09','기존 합성 사원 출퇴근',?)
                """, TENANT_ID, originalNetwork, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,
                    client_command_id,source,validated_ip,network_id,assigned_work_date)
                SELECT ?,gen_random_uuid(),md5('worklog-demo-2026:employee:1')::uuid,e.kind,e.at_time,e.at_time,
                    gen_random_uuid(),'IP','192.0.2.26',?,DATE '2026-11-10'
                FROM (VALUES ('IN',TIMESTAMPTZ '2026-11-10 09:00+09'),('OUT',TIMESTAMPTZ '2026-11-10 18:00+09')) e(kind,at_time)
                """, TENANT_ID, originalNetwork);
        db.update("""
                INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision)
                VALUES (?,md5('worklog-demo-2026:employee:1')::uuid,DATE '2026-11-10',2,0)
                """, TENANT_ID);
        db.update("""
                INSERT INTO tna.calendar_version(tenant_id,id,revision,valid_from,valid_to,reason,created_by)
                VALUES (?,?,1,DATE '2026-01-01',DATE '2027-01-01','가상 달력',?)
                """, TENANT_ID, calendar, ACCOUNT_ID);
        db.update("""
                INSERT INTO tna.calendar_day(tenant_id,version_id,work_date,kind,name,basis)
                SELECT ?,?,d::date,CASE WHEN extract(isodow FROM d)<=5 THEN 'WORKDAY' ELSE 'NON_WORKDAY' END,
                    '일정','가상 달력'
                FROM generate_series(TIMESTAMP '2026-01-01',TIMESTAMP '2026-12-31',INTERVAL '1 day') d
                """, TENANT_ID, calendar);
    }
}
