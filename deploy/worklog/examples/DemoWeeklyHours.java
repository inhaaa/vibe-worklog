import static kr.tna.common.auth.LocalDemoLogin.ACCOUNT_ID;
import static kr.tna.common.auth.LocalDemoLogin.TENANT_ID;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import kr.tna.TnaApplication;
import kr.tna.clock.ClockData.Event;
import kr.tna.clock.ClockMapper;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.common.tenant.TenantTransactions;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.org.OrgCommands;
import kr.tna.request.LeaveWorkflowMapper;
import kr.tna.schedule.ScheduleData;
import kr.tna.schedule.ScheduleMapper;
import kr.tna.workspace.ProfileCompanyMapper;
import kr.tna.worktime.WorktimeMapper;
import kr.tna.worktime.WorktimeService;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** Standalone import for the previously seeded public WorkLog demo. Never part of the web application. */
public final class DemoWeeklyHours {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate UNTIL = LocalDate.of(2027, 1, 1);
    private static final Map<String, String> URLS = Map.of(
            "jdbc:postgresql://db:5432/worklog_demo", "worklog_demo",
            "jdbc:postgresql://db:5432/worklog_demo_weekly_20261212", "worklog_demo_weekly_20261212");
    private static final UUID NETWORK = key("network");
    private static final String IP = "192.0.2.27";
    private static final String OUTSIDE_IP = "198.51.100.27";

    private final JdbcTemplate jdbc;
    private final TenantTransactions transactions;
    private final ClockMapper events;
    private final ClockService clocks;
    private final WorktimeMapper results;
    private final WorktimeService worktime;
    private final ProfileCompanyMapper company;
    private final LeaveWorkflowMapper workflow;

    DemoWeeklyHours(ApplicationContext app) {
        jdbc = new JdbcTemplate(app.getBean("dataSource", DataSource.class));
        transactions = app.getBean(TenantTransactions.class);
        events = app.getBean(ClockMapper.class);
        results = app.getBean(WorktimeMapper.class);
        company = app.getBean(ProfileCompanyMapper.class);
        workflow = app.getBean(LeaveWorkflowMapper.class);
        // Only these two private service instances see the simulated end of December.
        Clock fixture = Clock.fixed(UNTIL.atStartOfDay(SEOUL).toInstant(), SEOUL);
        var commands = app.getBean(BusinessCommands.class);
        clocks = new ClockService(events, app.getBean(ScheduleMapper.class), commands, fixture);
        worktime = new WorktimeService(results, app.getBean(EmployeeAdminMapper.class), clocks, commands,
                app.getBean(CompanyReadAccess.class), app.getBean(OrgCommands.class), fixture, transactions);
    }

    static boolean allowed(String url, String profile) {
        return url != null && URLS.containsKey(url) && "public-demo".equals(profile);
    }

    public static void main(String[] args) {
        String url = System.getenv("TNA_JDBC_URL");
        if (args.length != 1 || !Set.of("import", "verify").contains(args[0])
                || !allowed(url, System.getenv("SPRING_PROFILES_ACTIVE"))) {
            throw new IllegalArgumentException("공개 데모 전용 DB와 프로필, import 또는 verify가 필요합니다.");
        }
        try (var app = SpringApplication.run(TnaApplication.class,
                "--spring.profiles.active=public-demo", "--server.address=127.0.0.1", "--server.port=0",
                "--spring.datasource.url=" + url, "--spring.datasource.username=tna_app",
                "--tna.auth.url=" + url, "--tna.auth.username=tna_auth", "--spring.flyway.enabled=false",
                "--tna.operator.enabled=false", "--tna.daily-batch.enabled=false", "--tna.notification-mail.enabled=false")) {
            if (!Arrays.equals(app.getEnvironment().getActiveProfiles(), new String[]{"public-demo"}))
                throw new IllegalStateException("공개 데모 단독 프로필이 필요합니다.");
            new DemoWeeklyHours(app).run(URLS.get(url), args[0].equals("import"));
        }
    }

    private static UUID key(String suffix) {
        return UUID.nameUUIDFromBytes(("demo-weekly-20261212:" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    record Span(LocalTime start, LocalTime end) {}

    static int extraMinutes(String number, LocalDate date) {
        return switch (number) {
            case "99999", "20260004" -> 120;
            case "26001", "20260001" -> date.getDayOfWeek().getValue() <= 2 ? 180 : 120;
            case "26002", "20260002" -> 180;
            case "25001", "20250001" -> date.getDayOfWeek().getValue() <= 4 ? 120 : 0;
            default -> 0;
        };
    }

    static Span span(LocalTime start, LocalTime end, String leave, int extra) {
        return span(start, end, leave, extra, List.of());
    }

    static Span span(LocalTime start, LocalTime end, String leave, int extra, List<ScheduleData.Break> breaks) {
        if ("FULL".equals(leave)) return null;
        var middle = start.plus(Duration.between(start, end).dividedBy(2));
        var first = breaks.stream().filter(b -> b.startTime().isBefore(middle))
                .min(java.util.Comparator.comparing(ScheduleData.Break::startTime)).orElse(null);
        if ("AM".equals(leave)) return new Span(first == null ? middle : first.endTime(), end);
        if ("PM".equals(leave)) return new Span(start, first == null ? middle : first.startTime());
        var finish = end.plusMinutes(extra);
        return new Span(start, finish.isBefore(end) ? end : finish);
    }

    record Employee(UUID id, String number, int position) {}
    record Counts(int days, int requests, int calculated) {}

    private void run(String database, boolean write) {
        var staff = transactions.execute(TENANT_ID, () -> roster(database));
        int people = 0, days = 0, requests = 0, calculated = 0;
        if (write) {
            for (Employee e : staff) {
                Counts counts = transactions.execute(TENANT_ID, () -> fill(e));
                if (counts == null) continue;
                days += counts.days();
                requests += counts.requests();
                calculated += counts.calculated();
                if (++people % 10 == 0)
                    System.out.printf("WEEKLY_IMPORT staff=%d days=%d requests=%d calculated=%d%n", people, days, requests, calculated);
            }
            System.out.printf("WEEKLY_ADDED staff=%d events=%d requests=%d calculated=%d%n", people, days * 2, requests, calculated);
        }
        transactions.execute(TENANT_ID, () -> {
            verify(staff);
            return null;
        });
    }

    List<Employee> roster(String database) {
        boolean ok = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT current_database()=? AND session_user='tna_app' AND current_user='tna_app'
                  AND EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolsuper AND NOT rolbypassrls)
                  AND NOT EXISTS (
                    SELECT FROM unnest(ARRAY['platform.tenant_registry','tna.employee','tna.attendance_event',
                        'tna.org_audit_event','tna.day_input_revision','tna.work_confirmation','tna.day_result',
                        'tna.approval_request','tna.schedule_assignment','tna.allowed_network']) t(name)
                    WHERE NOT row_security_active(name::regclass))
                  AND EXISTS (SELECT FROM platform.tenant_registry WHERE id=? AND active)
                  AND (SELECT count(*) FROM tna.calendar_effective_day
                       WHERE tenant_id=? AND work_date>=? AND work_date<?)=61
                  AND EXISTS (SELECT FROM tna.org_audit_event
                      WHERE tenant_id=? AND command_id=md5('worklog-demo-2026:import')::uuid
                        AND actor_account_id=? AND action='PUBLIC_DEMO_2026_IMPORT'
                        AND after_state @> '{"synthetic":true,"employees":100}')
                """, Boolean.class, database, TENANT_ID, TENANT_ID, FROM, UNTIL, TENANT_ID, ACCOUNT_ID));
        if (!ok) throw new IllegalStateException("전용 DB·테넌트·RLS·기존 가상 자료 확인 실패");
        var rows = jdbc.query("""
                WITH synthetic AS (
                    SELECT n,md5('worklog-demo-2026:employee:'||n)::uuid AS id FROM generate_series(1,100) n
                )
                SELECT e.id,e.employee_no,coalesce(s.n,0) AS position
                FROM tna.employee e LEFT JOIN synthetic s ON s.id=e.id
                WHERE e.tenant_id=? AND e.active AND NOT e.appointment_cancelled
                  AND e.joined_on<=? AND (e.left_on IS NULL OR e.left_on>=?)
                  AND (s.n IS NOT NULL OR e.employee_no IN ('99999','26001','26002','26003','25001',
                        '20260004','20260001','20260002','20260003','20250001'))
                ORDER BY position,e.employee_no
                """, (r, _) -> new Employee(r.getObject(1, UUID.class), r.getString(2), r.getInt(3)),
                TENANT_ID, FROM, UNTIL.minusDays(1));
        if (rows.size() != 105 || !rows.stream().filter(e -> e.position() == 0).map(Employee::id)
                .collect(java.util.stream.Collectors.toSet()).equals(LocalDemoLogin.SHARED_EMPLOYEE_IDS))
            throw new IllegalStateException("가상 사원 100명과 체험 계정 5명을 확인해 주세요.");
        return rows;
    }

    private boolean imported(UUID employee) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                    AND action='DEMO_WEEKLY_HOURS' AND target_id=? AND actor_account_id=?)
                """, Boolean.class, TENANT_ID, key("import:" + employee), employee, ACCOUNT_ID));
    }

    Counts fill(Employee e) {
        jdbc.execute("SET LOCAL lock_timeout='8s'");
        results.lockForWrite(TENANT_ID);
        if (imported(e.id())) return null;
        results.requireOpen(TENANT_ID, FROM, UNTIL.minusDays(1));
        // A dedicated documentation-only /32 avoids adding any routable network.
        jdbc.update("""
                INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,valid_to,reason,created_by)
                VALUES (?,?,'192.0.2.27/32','가상 11·12월 실적',?,?, '공개 데모 합성 기록 전용',?)
                ON CONFLICT (tenant_id,id) DO NOTHING
                """, TENANT_ID, NETWORK, FROM.atStartOfDay(SEOUL).toOffsetDateTime(),
                UNTIL.atStartOfDay(SEOUL).toOffsetDateTime(), ACCOUNT_ID);
        if (e.position() == 0) {
            jdbc.update("""
                    WITH gaps AS (
                        SELECT unnest(datemultirange(daterange(?,?,'[)'))
                            - coalesce(range_agg(daterange(valid_from,valid_to,'[)')), '{}'::datemultirange)) AS gap
                        FROM tna.schedule_assignment WHERE tenant_id=? AND employee_id=?
                          AND valid_from<? AND (valid_to IS NULL OR valid_to>?)
                    )
                    INSERT INTO tna.schedule_assignment
                        (tenant_id,id,employee_id,schedule_version_id,valid_from,valid_to,reason,created_by,updated_by)
                    SELECT ?,gen_random_uuid(),?,md5('worklog-demo-2026:schedule:1')::uuid,
                        lower(gap),upper(gap),'공개 데모 가상 일정',?,? FROM gaps
                    """, FROM, UNTIL, TENANT_ID, e.id(), UNTIL, FROM,
                    TENANT_ID, e.id(), ACCOUNT_ID, ACCOUNT_ID);
        }

        int shifts = 0, requests = 0;
        for (LocalDate day = FROM; day.isBefore(UNTIL); day = day.plusMonths(1)) {
            boolean requested = false;
            for (LocalDate date : candidates(e.id(), day)) {
                var snapshot = clocks.snapshot(TENANT_ID, e.id(), date);
                var schedule = snapshot.schedule();
                if (schedule == null || !schedule.workday() || !"WORKDAY".equals(snapshot.dayKind())
                        || !snapshot.events().isEmpty() || snapshot.confirmation() != null) continue;
                var outside = events.outsideWork(TENANT_ID, e.id(), date);
                if (outside != null && outside.kind().equals("BUSINESS_TRIP")) continue;
                String leave = WorktimeMapper.LeaveEffect.part(results.leaveEffects(TENANT_ID, e.id(), date));
                var span = span(schedule.startTime(), schedule.endTime(), leave, extraMinutes(e.number(), date), schedule.breaks());
                if (span == null) continue;
                UUID request = outside == null ? null : outside.requestId();
                if (leave == null && request == null && !requested && e.position() <= 3) {
                    request = remote(e.id(), date);
                    if (request != null) {
                        requests++;
                        requested = true;
                    }
                }
                recordEvent(e.id(), date, "IN", span.start(), request);
                recordEvent(e.id(), date, "OUT", span.end(), request);
                if (!clocks.autoConfirm(TENANT_ID, e.id(), date, null))
                    throw new IllegalStateException("휴게 자동 확인 실패 " + e.number() + " " + date);
                shifts++;
            }
        }
        int calculated = worktime.calculateDatesAsSystem(TENANT_ID, null, e.id(), FROM.datesUntil(UNTIL).toList());
        jdbc.update("""
                INSERT INTO tna.org_audit_event(tenant_id,id,command_id,actor_account_id,action,target_kind,target_id,
                    input_hash,reason,before_state,after_state,request_trace_id)
                VALUES (?,?,?,?,'DEMO_WEEKLY_HOURS','EMPLOYEE',?,?,
                    '공개 데모 2026년 11·12월 주간 근무 테스트','null'::jsonb,
                    jsonb_build_object('synthetic',true,'days',?,'requests',?,'calculated',?),?)
                """, TENANT_ID, UUID.randomUUID(), key("import:" + e.id()), ACCOUNT_ID, e.id(),
                OrgCommands.fingerprint(e.id(), FROM, UNTIL), shifts, requests, calculated, UUID.randomUUID());
        return new Counts(shifts, requests, calculated);
    }

    private List<LocalDate> candidates(UUID employee, LocalDate month) {
        return jdbc.queryForList("""
                SELECT c.work_date FROM tna.calendar_effective_day c
                WHERE c.tenant_id=? AND c.kind='WORKDAY' AND c.work_date>=? AND c.work_date<?
                  AND NOT EXISTS (SELECT FROM tna.attendance_event a
                      WHERE a.tenant_id=c.tenant_id AND a.employee_id=? AND a.assigned_work_date=c.work_date)
                  AND NOT EXISTS (SELECT FROM tna.approval_request r
                      WHERE r.tenant_id=c.tenant_id AND r.target_employee_id=?
                        AND c.work_date BETWEEN r.from_date AND r.to_date
                        AND (r.kind='ATTENDANCE_CORRECTION' OR r.status='PENDING'))
                ORDER BY c.work_date
                """, LocalDate.class, TENANT_ID, month, month.plusMonths(1), employee, employee);
    }

    private void recordEvent(UUID id, LocalDate date, String kind, LocalTime at, UUID outside) {
        var event = new Event(UUID.randomUUID(), kind, date.atTime(at).atZone(SEOUL).toInstant(), date);
        UUID command = key(id + ":" + date + ":" + kind);
        if (outside != null && events.network(TENANT_ID, OUTSIDE_IP, event.occurredAt()) != null)
            throw new IllegalStateException("사외 근무 예시 주소가 허용망에 포함되어 있습니다.");
        int rows = outside == null ? events.event(TENANT_ID, id, event, command, IP, NETWORK)
                : events.outsideEvent(TENANT_ID, id, event, command, OUTSIDE_IP, outside);
        if (rows != 1 || events.advanceInput(TENANT_ID, id, date) != 1)
            throw new IllegalStateException("출퇴근 원천·개정 저장 실패");
    }

    /** Materialize the same fixture history as the December roster, only on previously empty days. */
    private UUID remote(UUID employee, LocalDate date) {
        UUID id = key(employee + ":remote:" + date);
        var submitted = date.minusDays(1).atTime(9, 0).atZone(SEOUL).toOffsetDateTime();
        int added = jdbc.update("""
                INSERT INTO tna.approval_request(tenant_id,id,target_employee_id,author_account_id,kind,status,
                    current_approver_id,approver_assignment_id,approver_assignment_version,submitted_at,reason,
                    from_date,to_date,client_command_id,version,form_version_id,outside_work_kind)
                SELECT a.tenant_id,?,a.employee_id,u.id,'OUTSIDE_WORK','APPROVED',a.approver_employee_id,a.id,a.version,
                    ?,'공개 데모 주간 근무 예시 · 재택',?,?,?,1,v.id,'REMOTE'
                FROM tna.approver_assignment a
                JOIN tna.tenant_account u ON u.tenant_id=a.tenant_id AND u.employee_id=a.employee_id
                JOIN tna.tenant_account p ON p.tenant_id=a.tenant_id AND p.employee_id=a.approver_employee_id
                JOIN tna.role_grant g ON g.tenant_id=p.tenant_id AND g.account_id=p.id
                JOIN tna.request_form f ON f.tenant_id=a.tenant_id AND f.kind='OUTSIDE_WORK'
                JOIN tna.request_form_version v ON v.tenant_id=f.tenant_id AND v.form_id=f.id
                WHERE a.tenant_id=? AND a.employee_id=? AND a.superseded_at IS NULL
                  AND a.employee_id<>a.approver_employee_id AND a.valid_from<=? AND (a.valid_to IS NULL OR a.valid_to>?)
                  AND p.active AND p.credential_set AND g.role='APPROVER' AND g.active
                  AND v.enabled AND v.revision=1 AND v.route_version_id IS NULL AND v.effective_from<=?
                  AND NOT EXISTS (SELECT FROM tna.approval_request r WHERE r.tenant_id=a.tenant_id
                      AND r.target_employee_id=a.employee_id AND ? BETWEEN r.from_date AND r.to_date)
                ORDER BY f.code,u.id LIMIT 1
                """, id, submitted, date, date, key("submit:" + id), TENANT_ID, employee, date, date, date, date);
        if (added == 0) return null;
        jdbc.update("""
                INSERT INTO tna.request_approval_step(tenant_id,request_id,step_number,role,original_approver_id,
                    approver_id,status,decided_by,decided_at,reason)
                SELECT tenant_id,id,1,'결재자',current_approver_id,current_approver_id,'APPROVED',current_approver_id,
                    submitted_at+interval '1 hour','가상 재택 일정 확인'
                FROM tna.approval_request WHERE tenant_id=? AND id=?
                """, TENANT_ID, id);
        jdbc.update("""
                INSERT INTO tna.approval_event(tenant_id,id,request_id,event_kind,actor_account_id,from_status,to_status,
                        reason,new_approver_id,created_at,step_number)
                SELECT tenant_id,?,id,'SUBMITTED',author_account_id,NULL,'PENDING',reason,current_approver_id,submitted_at,1
                FROM tna.approval_request WHERE tenant_id=? AND id=?
                UNION ALL
                SELECT r.tenant_id,?,r.id,'APPROVED',p.id,'PENDING','APPROVED','가상 재택 일정 확인',
                    NULL,r.submitted_at+interval '1 hour',1
                FROM tna.approval_request r JOIN tna.tenant_account p
                    ON p.tenant_id=r.tenant_id AND p.employee_id=r.current_approver_id AND p.active AND p.credential_set
                WHERE r.tenant_id=? AND r.id=?
                """, UUID.randomUUID(), TENANT_ID, id, UUID.randomUUID(), TENANT_ID, id);
        jdbc.update("""
                INSERT INTO tna.request_effect(tenant_id,id,request_id,employee_id,effect_kind,validated_input_refs,
                        effective_at,created_by)
                SELECT r.tenant_id,?,r.id,r.target_employee_id,'OUTSIDE_WORK',
                    jsonb_build_array(jsonb_build_object('kind','REMOTE','from',r.from_date,'to',r.to_date)),
                    r.submitted_at+interval '1 hour',p.id
                FROM tna.approval_request r JOIN tna.tenant_account p
                    ON p.tenant_id=r.tenant_id AND p.employee_id=r.current_approver_id AND p.active AND p.credential_set
                WHERE r.tenant_id=? AND r.id=?
                """, UUID.randomUUID(), TENANT_ID, id);
        if (workflow.reviseDay(TENANT_ID, employee, date, 0) != 1)
            throw new IllegalStateException("재택 승인 개정 실패");
        return id;
    }

    static boolean fullWeek(LocalDate monday, int unknownDays) {
        return !monday.isBefore(FROM) && monday.plusDays(6).isBefore(UNTIL) && unknownDays == 0;
    }

    static boolean hasMonthlyWork(int people, int days, int expected) {
        return people == expected && days >= expected;
    }

    private void verifyMonth(LocalDate month, int expected) {
        record Work(int people, int days, long minutes) {}
        var work = jdbc.queryForObject("""
                WITH marked AS MATERIALIZED (
                    SELECT DISTINCT tenant_id,target_id FROM tna.org_audit_event
                    WHERE tenant_id=? AND action='DEMO_WEEKLY_HOURS' AND actor_account_id=?
                ), latest AS MATERIALIZED (
                    SELECT DISTINCT ON (r.employee_id,r.work_date) r.tenant_id,r.employee_id,r.work_date,
                           r.input_revision,r.review_revision,r.actual_work_millis,r.rule_version
                    FROM tna.day_result r
                    WHERE r.tenant_id=? AND r.work_date>=? AND r.work_date<?
                    ORDER BY r.employee_id,r.work_date,r.result_revision DESC
                ), shifts AS MATERIALIZED (
                    SELECT a.tenant_id,a.employee_id,a.valid_from,a.valid_to,d.weekday
                    FROM tna.effective_schedule_assignment a
                    JOIN tna.schedule_day d ON d.tenant_id=a.tenant_id AND d.version_id=a.schedule_version_id
                    WHERE a.tenant_id=? AND d.workday
                ), days AS MATERIALIZED (
                    SELECT tenant_id,work_date FROM tna.calendar_effective_day
                    WHERE tenant_id=? AND work_date>=? AND work_date<? AND kind='WORKDAY'
                )
                SELECT count(DISTINCT r.employee_id), count(*), coalesce(sum(r.actual_work_millis),0)/60000
                FROM latest r
                JOIN tna.day_input_revision v USING (tenant_id,employee_id,work_date,input_revision,review_revision)
                JOIN marked m ON m.tenant_id=r.tenant_id AND m.target_id=r.employee_id
                JOIN days c ON c.tenant_id=r.tenant_id AND c.work_date=r.work_date
                JOIN shifts a ON a.tenant_id=r.tenant_id AND a.employee_id=r.employee_id
                    AND a.valid_from<=r.work_date AND (a.valid_to IS NULL OR a.valid_to>r.work_date)
                    AND a.weekday=extract(isodow FROM r.work_date)
                WHERE r.rule_version='CALC-4' AND r.actual_work_millis>0
                """, (r, _) -> new Work(r.getInt(1), r.getInt(2), r.getLong(3)),
                TENANT_ID, ACCOUNT_ID, TENANT_ID, month, month.plusMonths(1),
                TENANT_ID, TENANT_ID, month, month.plusMonths(1));
        if (work == null || !hasMonthlyWork(work.people(), work.days(), expected))
            throw new IllegalStateException("월별 근무일 실근로 누락 " + month + " " + work);
        System.out.printf("MONTHLY_ACTUAL month=%s people=%d days=%d minutes=%d%n",
                month, work.people(), work.days(), work.minutes());
    }

    void verify(List<Employee> staff) {
        company.lock(TENANT_ID);
        if (!staff.stream().allMatch(e -> imported(e.id())))
            throw new IllegalStateException("가상 사원별 감사 이력 부족");
        Long days = jdbc.queryForObject("""
                SELECT count(DISTINCT (r.employee_id,r.work_date)) FROM tna.day_result r
                JOIN tna.org_audit_event a ON a.tenant_id=r.tenant_id AND a.target_id=r.employee_id
                    AND a.action='DEMO_WEEKLY_HOURS' AND a.actor_account_id=?
                WHERE r.tenant_id=? AND r.work_date>=? AND r.work_date<? AND r.rule_version='CALC-4'
                """, Long.class, ACCOUNT_ID, TENANT_ID, FROM, UNTIL);
        if (days == null || days != staff.size() * FROM.datesUntil(UNTIL).count())
            throw new IllegalStateException("가상 일별 집계 부족 " + days);
        for (var month : List.of(FROM, FROM.plusMonths(1))) {
            verifyMonth(month, staff.size());
            var rows = company.weeklyHours(TENANT_ID, month.with(java.time.DayOfWeek.MONDAY),
                    month.plusMonths(1).minusDays(1).with(java.time.DayOfWeek.SUNDAY).plusDays(1), LocalDate.now(SEOUL),
                    48L * 3_600_000, Long.MAX_VALUE);
            long limit = 52 * 3_600_000L;
            var measured = rows.stream().filter(r -> r.weekStart().getMonth() == month.getMonth()
                    && fullWeek(r.weekStart(), r.unknownDays())
                    && LocalDemoLogin.SHARED_EMPLOYEE_IDS.contains(r.employeeId())).toList();
            long below = measured.stream().filter(r -> r.actualMillis() < limit).count();
            long exact = measured.stream().filter(r -> r.actualMillis() == limit).count();
            long over = measured.stream().filter(r -> r.actualMillis() > limit).count();
            System.out.printf("WEEKLY_RESULT month=%s near=%d exact=%d over=%d%n", month, below, exact, over);
            for (var r : measured)
                System.out.printf("WEEKLY_ROW date=%s no=%s minutes=%d unknown=%d%n",
                        r.weekStart(), r.employeeNo(), r.actualMillis() / 60_000, r.unknownDays());
            if (below == 0 || exact == 0 || over == 0)
                throw new IllegalStateException("대상 월 52시간 경계 사례 부족 " + month);
        }
        System.out.println("WEEKLY_VERIFIED days=" + days);
    }
}
