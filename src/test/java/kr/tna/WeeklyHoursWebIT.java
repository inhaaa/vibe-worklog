package kr.tna;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.TenantTransactions;
import kr.tna.org.AccountData.ApproverForm;
import kr.tna.org.ApproverService;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.request.RequestData.CorrectionForm;
import kr.tna.request.RequestData.DecisionForm;
import kr.tna.worktime.WorktimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 담당자 '주 52시간' 탭: 조회 월과 겹치는 주의 실근로 합계 48시간 이상만, 회사 안에서만, 근태 담당자만 본다. */
@SpringBootTest
@AutoConfigureMockMvc
class WeeklyHoursWebIT {
    private static final String PAGE_JSON = "application/vnd.worklog.page+json";
    private static final String MONTH = "2026-10";
    // UTC는 10월 29일이지만 업무 기준인 서울에서는 10월 30일이다.
    private static final Instant NOW = Instant.parse("2026-10-29T16:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class WeeklyTestClock {
        @Bean @Primary Clock weeklyClock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }

    @Autowired MockMvc mvc;
    @Autowired TenantTransactions transactions;
    @Autowired ClockService clocks;
    @Autowired WorktimeService worktime;
    @Autowired ApproverService approvers;
    @Autowired LeaveWorkflowService workflow;
    private JdbcTemplate db;
    private UUID tenant;
    private TnaPrincipal admin, worker, stale;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry props) {
        var fixture = DatabaseFixture.start();
        props.add("spring.datasource.url", fixture::jdbcUrl);
        props.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        props.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        props.add("tna.auth.url", fixture::jdbcUrl);
        props.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        props.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    private static final long H = 3_600_000L;

    @BeforeEach
    void results() {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        tenant = company();
        admin = member(tenant, "ADMIN", "ATTENDANCE_ADMIN");
        worker = member(tenant, "E01", null);
        var b = member(tenant, "E02", null);
        var c = member(tenant, "E03", null);
        var d = member(tenant, "E04", null);
        var e = member(tenant, "E05", null);
        var f = member(tenant, "E06", null);
        stale = member(tenant, "E07", null);
        week(worker, "2026-10-05", 5, 53 * H / 5, 9 * H);      // 53시간: 초과 (인정 연장 9시간은 첫날)
        week(b, "2026-10-05", 5, 49 * H / 5, 0L);              // 49시간: 임박
        week(c, "2026-10-05", 5, 47 * H / 5, 0L);              // 47시간: 행 없음
        week(d, "2026-10-12", 4, 50 * H / 4, 0L);              // 50시간 + 확인 전 하루
        result(d, "2026-10-16", 1, null, null);
        week(e, "2026-09-28", 5, 49 * H / 5, 0L);              // 월 경계: 9-28~10-04 주도 포함
        week(f, "2026-11-02", 1, 60 * H, 0L);                  // 조회 월과 겹치지 않는 주
        week(stale, "2026-10-19", 5, 10 * H, 0L);              // 50시간 + 최신 결과가 현재가 아닌 하루(합계 제외, 확인 전)
        result(stale, "2026-10-24", 1, 9 * H, 0L);
        db.update("UPDATE tna.day_input_revision SET input_revision=2 WHERE tenant_id=? AND employee_id=? AND work_date=DATE '2026-10-24'",
                tenant, stale.employeeId());
        result(b, "2026-10-05", 2, 0L, 0L);                    // 최신 결과가 0이면 B의 그날 합계가 줄어든다
        UUID foreign = company();
        week(member(foreign, "E01", "ATTENDANCE_ADMIN"), "2026-10-05", 5, 60 * H / 5, 0L);
    }

    @Test
    void listsWeeksOfThe48HourThresholdWithLatestResultsInsideTheCompany() throws Exception {
        // B의 10-05 최신 결과가 0이라 B는 39.2시간으로 내려가 빠진다.
        mvc.perform(weekly(admin))
                .andExpect(status().isOk()).andExpect(view().name("company/attendance"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/month", MONTH))
                .andExpect(ReactPageAssertions.data("/weeklyHours/status", "ALL"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/truncated", false))
                .andExpect(jsonPath("$.data.weeklyHours.rows.length()").value(4))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/employeeNo", "E01"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/employeeName", "합성 E01"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/employeeId", worker.employeeId()))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/status", "OVER"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/weekStart", "2026-10-05"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/weekEnd", "2026-10-11"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/actualMillis", (int) (53 * H)))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/approvedOvertimeMillis", (int) (9 * H)))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/unknownDays", 0))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/1/employeeNo", "E04"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/1/status", "NEAR"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/1/unknownDays", 1))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/2/employeeNo", "E07"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/2/actualMillis", (int) (50 * H)))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/2/unknownDays", 1))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/3/employeeNo", "E05"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/3/weekStart", "2026-09-28"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/3/status", "NEAR"))
                .andExpect(jsonPath("$.data.weeklyHours.error").doesNotExist());
    }

    @Test
    void filtersConfirmedWeeklyTotalsByStatusWithExactly52HoursInNear() throws Exception {
        week(member(tenant, "E08", null), "2026-10-12", 4, 13 * H, 0L);
        mvc.perform(weekly(admin).param("status", "NEAR")).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/status", "NEAR"))
                .andExpect(jsonPath("$.data.weeklyHours.rows.length()").value(4))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/employeeNo", "E08"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/status", "NEAR"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/3/weekStart", "2026-09-28"));
        mvc.perform(weekly(admin).param("status", "OVER")).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/status", "OVER"))
                .andExpect(jsonPath("$.data.weeklyHours.rows.length()").value(1))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/employeeId", worker.employeeId()));
        mvc.perform(weekly(admin).param("status", "UNKNOWN")).andExpect(status().isUnprocessableContent())
                .andExpect(ReactPageAssertions.dataPresent("/weeklyHours/error"))
                .andExpect(jsonPath("$.data.weeklyHours.rows").isEmpty());
    }

    @Test
    void countsTheMissingWorkdayBeforeTheSelectedMonthAndExcludesLeaveRestAndPreEmployment() throws Exception {
        var crossing = member(tenant, "E08", null);
        LocalDate start = LocalDate.parse("2026-09-28");
        LocalDate end = start.plusDays(6);
        var calendar = AttendanceSeed.calendar(db, transactions, clocks, worktime, admin, start, end,
                start.datesUntil(end).toArray(LocalDate[]::new));
        calendar.fullDayLeave(crossing, start.plusDays(5));
        calendar.employee(crossing.employeeId(), Set.copyOf(calendar.workdays()), List.of());
        db.update("UPDATE tna.employee SET joined_on=? WHERE tenant_id=? AND id=?",
                start.plusDays(1), tenant, crossing.employeeId());
        for (int offset : List.of(1, 3, 4)) {
            result(crossing, start.plusDays(offset).toString(), 1, 16 * H, 0L);
        }

        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/employeeNo", "E08"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/weekStart", "2026-09-28"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/actualMillis", (int) (48 * H)))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/unknownDays", 1));
    }

    @Test
    void countsOnlyPastEmployedDaysAndDoesNotCountAnExistingStaleResultTwice() throws Exception {
        var left = member(tenant, "E09", null);
        var current = member(tenant, "E10", null);
        LocalDate from = LocalDate.parse("2026-10-19");
        LocalDate through = from.plusDays(13);
        var calendar = AttendanceSeed.calendar(db, transactions, clocks, worktime, admin, from, through,
                from.datesUntil(through.plusDays(1)).toArray(LocalDate[]::new));
        for (var person : List.of(left, current, stale)) {
            calendar.employee(person.employeeId(), Set.copyOf(calendar.workdays()), List.of());
        }
        db.update("UPDATE tna.employee SET left_on=DATE '2026-10-23',active=false WHERE tenant_id=? AND id=?",
                tenant, left.employeeId());
        week(left, "2026-10-19", 4, 12 * H, 0L);
        week(current, "2026-10-26", 3, 16 * H, 0L);

        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/2/employeeNo", "E07"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/2/unknownDays", 2))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/employeeNo", "E09"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/4/unknownDays", 1))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/5/employeeNo", "E10"))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/5/unknownDays", 1));
    }

    @Test
    void countsWorkOnHolidaysAndUsesCurrentCorrectionEvidence() throws Exception {
        LocalDate start = LocalDate.parse("2026-10-05");
        LocalDate holiday = start.plusDays(5);
        LocalDate rest = start.plusDays(6);
        var calendar = AttendanceSeed.calendar(db, transactions, clocks, worktime, admin, start, rest,
                start.datesUntil(rest).toArray(LocalDate[]::new));
        calendar.employee(worker.employeeId(), Set.copyOf(start.datesUntil(holiday).toList()), List.of());
        db.update("UPDATE tna.calendar_day SET kind='HOLIDAY' WHERE tenant_id=? AND work_date=?", tenant, holiday);

        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/actualMillis", (int) (53 * H)))
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/unknownDays", 1));

        var approver = member(tenant, "APPROVER", "APPROVER");
        approvers.set(admin, new ApproverForm(worker.employeeId(), approver.employeeId(),
                LocalDate.parse("2026-10-30"), 0L, "합성 승인자", UUID.randomUUID()));
        UUID clear = correction(holiday, "CLEAR", "", "CLEAR", "");
        workflow.decide(approver, clear, new DecisionForm("APPROVE", 0L, "합성 승인", UUID.randomUUID()));
        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/unknownDays", 0));

        UUID set = correction(rest, "SET", "2026-10-11T00:00:00Z", "SET", "2026-10-11T09:00:00Z");
        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/unknownDays", 1));
        workflow.decide(approver, set, new DecisionForm("APPROVE", 0L, "합성 승인", UUID.randomUUID()));
        mvc.perform(weekly(admin)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/weeklyHours/rows/0/unknownDays", 1));
    }

    @Test
    void onlyAttendanceAdministratorsAndValidMonthsAreServed() throws Exception {
        mvc.perform(weekly(worker)).andExpect(status().isForbidden());
        for (String month : new String[]{"2026-13", "2026-1", "nope", "2999-01"}) {
            mvc.perform(weekly(admin).param("month", month))
                    .andExpect(status().isUnprocessableContent()).andExpect(view().name("company/attendance"))
                    .andExpect(ReactPageAssertions.dataPresent("/weeklyHours/error"))
                    .andExpect(jsonPath("$.data.weeklyHours.rows").isEmpty());
        }
    }

    private MockHttpServletRequestBuilder weekly(TnaPrincipal actor) {
        return get("/company/attendance").with(as(actor)).accept(PAGE_JSON).param("view", "weekly-hours").param("month", MONTH);
    }

    private UUID correction(LocalDate date, String inAction, String inAt, String outAction, String outAt) {
        var day = clocks.day(worker, date);
        // 저장 결과 없이 조회할 수 있도록 자동 재집계를 호출하는 웹 결재 단계는 생략한다.
        return workflow.submitCorrection(worker, new CorrectionForm(null, date, day.inputRevision(), day.sourceFingerprint(),
                inAction, inAt, outAction, outAt, false, false, "", null, null, false, "합성 정정", UUID.randomUUID()));
    }

    /** monday부터 days일 동안 날마다 perDay 실근로. 첫날에 인정 연장. */
    private void week(TnaPrincipal person, String monday, int days, long perDay, long overtimeOnFirst) {
        for (int i = 0; i < days; i++)
            result(person, LocalDate.parse(monday).plusDays(i).toString(), 1, perDay, i == 0 ? overtimeOnFirst : 0L);
    }

    private void result(TnaPrincipal person, String date, int revision, Long actual, Long overtime) {
        UUID run = UUID.randomUUID();
        LocalDate day = LocalDate.parse(date);
        db.update("""
                INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision,recalculation_required)
                VALUES (?,?,?,1,0,false) ON CONFLICT DO NOTHING""", person.tenantId(), person.employeeId(), day);
        db.update("""
                INSERT INTO tna.calculation_run(tenant_id,id,employee_id,requested_by,from_date,to_date,expanded_from,expanded_to,engine_version)
                VALUES (?,?,?,NULL,?,?,?,?,'CALC-3')""", person.tenantId(), run, person.employeeId(), day, day, day, day);
        db.update("""
                INSERT INTO tna.day_result(tenant_id,id,run_id,employee_id,work_date,result_revision,input_revision,review_revision,
                  source_fingerprint,rule_version,status,leave_days,reason_codes,input_refs,actual_work_millis,approved_overtime_millis)
                VALUES (?,?,?,?,?,?,1,0,?,'CALC-3','CALCULATED',0,'[]'::jsonb,'[]'::jsonb,?,?)""",
                person.tenantId(), UUID.randomUUID(), run, person.employeeId(), day, revision, "b".repeat(64), actual, actual == null ? null : overtime);
    }

    private UUID company() {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 근태예외 회사')", id, "EXC-" + id);
        return id;
    }

    private TnaPrincipal member(UUID company, String number, String role) {
        UUID employee = UUID.randomUUID(), account = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,DATE '2025-01-01')",
                company, employee, number, "합성 " + number);
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,'synthetic-unused')",
                company, account, employee, account + "@example.test");
        var roles = role == null ? Set.of("EMPLOYEE") : Set.of("EMPLOYEE", role);
        for (String value : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", company, account, value);
        return new TnaPrincipal(company, account, employee, 1, roles, NOW);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(TnaPrincipal actor) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
    }
}
