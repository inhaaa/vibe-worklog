package kr.tna;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.web.ReactPageViewResolver;
import kr.tna.org.BulkData;
import kr.tna.org.EmployeeService;
import kr.tna.org.OrgBulkService;
import kr.tna.org.OrgData.EmployeeForm;
import kr.tna.org.OrgException;
import kr.tna.worktime.AttendanceMonthCloseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static kr.tna.MonthCloseExportIT.as;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PayrollEmploymentBoundaryIT {
    private static final YearMonth MONTH = YearMonth.of(2024, 11);
    private static final YearMonth MARCH = YearMonth.of(2024, 3);
    private static final String EMPLOYEE_NO = "PAY-BOUNDARY";
    private static final String EMPLOYEE_NAME = "합성 퇴사자";
    private static final String ADMIN = "/admin/payroll/handoffs";
    private static final String INBOX = "/payroll/handoffs";
    private static final String HASH = PasswordPolicy.passwordEncoder().encode("Synthetic payroll boundary 56!");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired EmployeeService employees;
    @Autowired OrgBulkService bulk;
    @Autowired AttendanceMonthCloseService closure;
    @Autowired MockMvc mvc;
    private JdbcTemplate db;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        var fixture = DatabaseFixture.start();
        properties.add("spring.datasource.url", fixture::jdbcUrl);
        properties.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        properties.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        properties.add("tna.auth.url", fixture::jdbcUrl);
        properties.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        properties.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    @BeforeEach
    void syntheticDatabase() { db = new JdbcTemplate(DatabaseFixture.start().adminDataSource()); }

    @Test
    void movingMonthEndExitRequiresReopeningAndOnlyNovemberCanBePublishedAgain() throws Exception {
        var admin = seedAdmin("합성 급여 경계 회사");
        var reviewer = seedReviewer(admin);
        UUID tenant = admin.tenantId();
        LocalDate joined = MONTH.atDay(1), originalExit = MONTH.atEndOfMonth(), nextExit = originalExit.plusDays(1);
        UUID employee = seedEmployee(tenant, EMPLOYEE_NO, EMPLOYEE_NAME, joined, originalExit);
        seedRestDays(admin, employee, joined, nextExit);
        close(admin, MONTH, "CLOSE", 0, UUID.randomUUID());
        UUID settlement = seedExit(admin, employee, EMPLOYEE_NAME, joined, originalExit);
        String handoff = publish(admin, MONTH, 1, 1).required("id").asString();

        var individual = new EmployeeForm(EMPLOYEE_NO, EMPLOYEE_NAME, joined, nextExit, true, 0L, "합성 퇴사일 변경", UUID.randomUUID());
        var sheet = new BulkData.Form<>(UUID.randomUUID(), "합성 퇴사일 일괄 변경", List.of(
                new BulkData.EmployeeRow(UUID.randomUUID().toString(), employee, 0L, BulkData.Operation.UPDATE,
                        EMPLOYEE_NO, EMPLOYEE_NAME, joined, nextExit, true)));
        var singleError = assertThrows(OrgException.class, () -> employees.update(admin, employee, individual));
        var bulkError = assertThrows(OrgException.class, () -> bulk.employees(admin, sheet));
        for (var error : List.of(singleError, bulkError)) {
            assertEquals(409, error.status());
            assertTrue(error.getMessage().contains("2024-11 급여 인계가 발행되었습니다"), error.getMessage());
        }
        assertEquals(originalExit, employees.get(admin, employee).leftOn());
        assertEquals(0L, employees.get(admin, employee).version());

        UUID reopen = UUID.randomUUID();
        var reopened = close(admin, MONTH, "REOPEN", 1, reopen);
        assertEquals("OPEN", reopened.status());
        assertEquals(2L, reopened.version());
        assertEquals(handoff, db.queryForObject("""
                SELECT before_state->>'handoffId' FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                """, String.class, tenant, reopen));

        assertEquals(employee, bulk.employees(admin, sheet).rows().getFirst().id());
        assertEquals(nextExit, employees.get(admin, employee).leftOn());
        assertEquals(originalExit, db.queryForObject("SELECT left_on FROM tna.payroll_handoff_exit WHERE tenant_id=? AND handoff_id=?",
                LocalDate.class, tenant, UUID.fromString(handoff)));

        assertEquals(3L, close(admin, MONTH, "CLOSE", 2, UUID.randomUUID()).version());
        var next = publish(admin, MONTH, 3, 0);
        assertEquals(2L, next.required("revision").asLong());
        var nextDetail = detail(reviewer, next.required("id").asString());
        assertEquals(30, nextDetail.at("/attendance/0/employedDays").asInt());
        assertEquals(employee.toString(), nextDetail.at("/attendance/0/employeeId").asString());
        assertEquals(0, nextDetail.at("/handoff/exitCount").asInt());
        assertTrue(nextDetail.required("exits").isEmpty());
        assertEquals("SUPERSEDED", detail(reviewer, handoff).at("/handoff/status").asString());

        YearMonth december = MONTH.plusMonths(1);
        close(admin, december, "CLOSE", 0, UUID.randomUUID());
        var decemberPreview = assertBlocked(admin, december, "EXIT_DATE_MISMATCH");
        assertEquals(1, decemberPreview.required("exitExpected").asInt());
        assertEquals(0, decemberPreview.required("exitReady").asInt());
        assertEquals(originalExit, db.queryForObject("SELECT left_on FROM tna.leave_exit_settlement WHERE tenant_id=? AND id=?",
                LocalDate.class, tenant, settlement));
    }

    @Test
    void anExitMovingToNextMonthInvalidatesTheFirstPublishPreviewForTheSameClosure() throws Exception {
        var admin = seedAdmin("합성 발행 전 퇴사자 변경 회사");
        UUID tenant = admin.tenantId();
        LocalDate joined = MONTH.atDay(1), originalExit = MONTH.atEndOfMonth(), nextExit = originalExit.plusDays(1);
        UUID employee = seedEmployee(tenant, EMPLOYEE_NO, EMPLOYEE_NAME, joined, originalExit);
        seedRestDays(admin, employee, joined, nextExit);
        close(admin, MONTH, "CLOSE", 0, UUID.randomUUID());
        seedExit(admin, employee, EMPLOYEE_NAME, joined, originalExit);
        var initial = preview(admin, MONTH);
        String token = initial.required("previewToken").asString();
        assertEquals(1, initial.required("exitReady").asInt());

        employees.update(admin, employee, new EmployeeForm(EMPLOYEE_NO, EMPLOYEE_NAME, joined, nextExit, true, 0L,
                "합성 퇴사일 변경", UUID.randomUUID()));
        var updated = preview(admin, MONTH);
        assertEquals(1, updated.required("closureVersion").asInt());
        assertEquals(0, updated.required("exitExpected").asInt());
        assertNotEquals(token, updated.required("previewToken").asString());
        mvc.perform(publishRequest(admin, MONTH, 1, token)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("마감 또는 퇴사 정산 자료가 바뀌었습니다. 준비 상태를 다시 확인해 주세요."));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM tna.payroll_handoff WHERE tenant_id=?",
                Integer.class, tenant));
        assertEquals(1, publish(admin, MONTH, 1, 0).required("revision").asInt());
    }

    @Test
    void zeroDayExitStaysOneRowAcrossDepartmentsAndCompaniesWithTheSameEmployeeNumber() throws Exception {
        var admin = seedAdmin("합성 회사 가");
        var reviewer = seedReviewer(admin);
        var foreignAdmin = seedAdmin("합성 회사 나");
        var foreignReviewer = seedReviewer(foreignAdmin);
        LocalDate first = MARCH.atDay(1), second = first.plusDays(1);
        UUID employee = seedEmployee(admin.tenantId(), EMPLOYEE_NO, EMPLOYEE_NAME, first, second);
        UUID foreignEmployee = seedEmployee(foreignAdmin.tenantId(), EMPLOYEE_NO, "타사 합성 퇴사자", first, first);
        assignDepartment(admin, employee, "TEAM-A", first, second);
        assignDepartment(admin, employee, "TEAM-B", second, null);
        seedResult(admin, employee, first, 28_800_000L);
        seedResult(admin, employee, second, 14_400_000L);
        seedResult(foreignAdmin, foreignEmployee, first, 3_600_000L);
        seedClosure(admin, MARCH, true);
        seedClosure(foreignAdmin, MARCH, true);
        UUID settlement = seedExit(admin, employee, EMPLOYEE_NAME, first, second);
        seedExit(foreignAdmin, foreignEmployee, "타사 합성 퇴사자", first, first);

        String id = publish(admin, MARCH, 1, 1).required("id").asString();
        String foreignId = publish(foreignAdmin, MARCH, 1, 1).required("id").asString();
        var local = detail(reviewer, id);
        assertEquals(1, local.at("/handoff/employeeCount").asInt());
        assertEquals(2, local.required("attendance").size());
        assertEquals(List.of("TEAM-A", "TEAM-B"), List.of(local.at("/attendance/0/organizationCode").asString(),
                local.at("/attendance/1/organizationCode").asString()));
        for (var row : local.required("attendance")) {
            assertEquals(employee.toString(), row.required("employeeId").asString());
            assertEquals(EMPLOYEE_NO, row.required("employeeNo").asString());
        }
        assertEquals(1, local.required("exits").size());
        assertEquals(employee.toString(), local.at("/exits/0/employeeId").asString());
        assertEquals(settlement.toString(), local.at("/exits/0/settlementId").asString());
        var settlementDays = local.at("/exits/0/settlementDays");
        assertTrue(settlementDays.isNumber());
        assertEquals(0.0, settlementDays.asDouble());
        var foreign = detail(foreignReviewer, foreignId);
        assertEquals(foreignEmployee.toString(), foreign.at("/exits/0/employeeId").asString());
        assertEquals(EMPLOYEE_NO, foreign.at("/attendance/0/employeeNo").asString());
        assertEquals(3_600_000L, foreign.at("/attendance/0/actualMillis").asLong());
        mvc.perform(get(INBOX + "/{id}", foreignId).with(as(reviewer))).andExpect(status().isNotFound());
    }

    @Test
    void openLegacyUnconfirmedAndUnsettledDocumentsCannotBePublished() throws Exception {
        var legacyAdmin = seedAdmin("합성 기존 마감 회사");
        LocalDate first = MARCH.atDay(1);
        seedEmployee(legacyAdmin.tenantId(), EMPLOYEE_NO, EMPLOYEE_NAME, first, first);
        var unchecked = closure.check(legacyAdmin, new AttendanceMonthCloseService.CheckForm(MARCH.toString()));
        assertEquals(1L, unchecked.uncalculatedDays());
        assertFalse(unchecked.canClose());
        var missingCalculation = assertThrows(OrgException.class,
                () -> close(legacyAdmin, MARCH, "CLOSE", 0, UUID.randomUUID()));
        assertEquals(409, missingCalculation.status());
        assertBlocked(legacyAdmin, MARCH, "MONTH_NOT_CLOSED", "EXIT_UNSETTLED");
        seedClosure(legacyAdmin, MARCH, false);
        assertBlocked(legacyAdmin, MARCH, "MONTH_DATA_MISSING", "EXIT_UNSETTLED");

        var unconfirmedAdmin = seedAdmin("합성 미확정 근태 회사");
        UUID employee = seedEmployee(unconfirmedAdmin.tenantId(), EMPLOYEE_NO, EMPLOYEE_NAME, first, first);
        seedResult(unconfirmedAdmin, employee, first, null);
        seedClosure(unconfirmedAdmin, MARCH, true);
        seedExit(unconfirmedAdmin, employee, EMPLOYEE_NAME, first, first);
        var preview = assertBlocked(unconfirmedAdmin, MARCH, "ATTENDANCE_UNCONFIRMED");
        assertEquals(EMPLOYEE_NO, preview.at("/blockers/0/employeeNo").asString());
        assertEquals(1, preview.required("exitReady").asInt());
    }

    @Test
    void aCapturedMonthWithLegacyPayrollRowsCannotBePublished() throws Exception {
        var admin = seedAdmin("합성 구버전 급여 열 회사");
        LocalDate first = MARCH.atDay(1);
        UUID employee = seedEmployee(admin.tenantId(), EMPLOYEE_NO, EMPLOYEE_NAME, first, first);
        seedResult(admin, employee, first, 28_800_000L);
        seedClosure(admin, MARCH, true);
        seedExit(admin, employee, EMPLOYEE_NAME, first, first);
        // 구버전에서 저장하지 않았던 급여 열을 합성 스냅샷에 재현한다.
        assertEquals(1, db.update("""
                UPDATE tna.attendance_month_export_row SET payroll_captured=false,approved_overtime_millis=NULL,
                  unapproved_extra_millis=NULL,night_work_millis=NULL,holiday_work_millis=NULL,late_count=NULL,late_millis=NULL,
                  early_leave_count=NULL,early_leave_millis=NULL,absence_days=NULL WHERE tenant_id=? AND employee_id=?
                """, admin.tenantId(), employee));

        var preview = assertBlocked(admin, MARCH, "ATTENDANCE_UNCONFIRMED");
        assertEquals(1, preview.required("closureVersion").asInt());
        assertEquals(1, preview.required("exitReady").asInt());
        assertEquals(EMPLOYEE_NO, preview.at("/blockers/0/employeeNo").asString());
    }

    @Test
    void anExitReceiptForAnEmployeeMissingFromTheCloseCannotBePublished() throws Exception {
        var admin = seedAdmin("합성 퇴사 사원 연결 불일치 회사");
        LocalDate first = MARCH.atDay(1);
        UUID present = seedEmployee(admin.tenantId(), "PAY-PRESENT", "마감에 포함된 합성 사원", first, null);
        seedResult(admin, present, first, 28_800_000L);
        seedClosure(admin, MARCH, true);
        // 마감 이후 발견된 이관 불일치라 해당 사원의 스냅샷 행은 없다.
        UUID missing = seedEmployee(admin.tenantId(), EMPLOYEE_NO, EMPLOYEE_NAME, first, first);
        seedExit(admin, missing, EMPLOYEE_NAME, first, first);

        var preview = assertBlocked(admin, MARCH, "EXIT_EMPLOYEE_MISMATCH");
        assertEquals(1, preview.required("exitExpected").asInt());
        assertEquals(0, preview.required("exitReady").asInt());
        assertEquals(EMPLOYEE_NO, preview.at("/blockers/0/employeeNo").asString());
    }

    private JsonNode preview(TnaPrincipal admin, YearMonth month) throws Exception {
        return ReactPageAssertions.envelope(mvc.perform(get(ADMIN).param("month", month.toString()).with(as(admin))
                .accept(ReactPageViewResolver.MEDIA_TYPE)).andExpect(status().isOk()).andReturn()).at("/data/payrollPreview");
    }

    private JsonNode publish(TnaPrincipal admin, YearMonth month, int version, int exits) throws Exception {
        var preview = preview(admin, month);
        assertTrue(preview.required("blockers").isEmpty(), preview.toString());
        assertEquals(exits, preview.required("exitExpected").asInt());
        assertEquals(exits, preview.required("exitReady").asInt());
        return JSON.readTree(mvc.perform(publishRequest(admin, month, version, preview.required("previewToken").asString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode assertBlocked(TnaPrincipal admin, YearMonth month, String... codes) throws Exception {
        var preview = preview(admin, month);
        assertTrue(preview.path("previewToken").isNull() || preview.path("previewToken").isMissingNode(), preview.toString());
        var actual = new java.util.HashSet<String>();
        preview.required("blockers").forEach(row -> actual.add(row.required("code").asString()));
        assertEquals(Set.of(codes), actual);
        var closureVersion = preview.path("closureVersion");
        int version = closureVersion.isNumber() ? closureVersion.asInt() : 1;
        mvc.perform(publishRequest(admin, month, version, "a".repeat(64))).andExpect(status().isConflict());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM tna.payroll_handoff WHERE tenant_id=? AND month_start=?",
                Integer.class, admin.tenantId(), month.atDay(1)));
        return preview;
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder publishRequest(
            TnaPrincipal admin, YearMonth month, int version, String token) {
        return post(ADMIN).with(as(admin)).with(csrf()).contentType("application/json").content(JSON.writeValueAsString(Map.of(
                "month", month.toString(), "closureVersion", version, "previewToken", token, "commandId", UUID.randomUUID())));
    }

    private JsonNode detail(TnaPrincipal reviewer, String handoff) throws Exception {
        return ReactPageAssertions.envelope(mvc.perform(get(INBOX + "/{id}", handoff).with(as(reviewer))
                .accept(ReactPageViewResolver.MEDIA_TYPE)).andExpect(status().isOk()).andReturn()).at("/data/payrollDetail");
    }

    private AttendanceMonthCloseService.Receipt close(TnaPrincipal admin, YearMonth month, String action, long version, UUID command) {
        return closure.change(admin, new AttendanceMonthCloseService.Command(month.toString(), action, version, "합성 마감 처리", command));
    }

    private TnaPrincipal seedAdmin(String companyName) {
        UUID tenant = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,?)",
                tenant, "PAY-BOUNDARY-" + tenant, companyName);
        return seedAccount(tenant, "PAY-ADMIN", "합성 담당자", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
    }

    private TnaPrincipal seedReviewer(TnaPrincipal admin) {
        return seedAccount(admin.tenantId(), "PAY-REVIEW", "합성 급여 담당", Set.of("EMPLOYEE", "PAYROLL_REVIEWER"));
    }

    private TnaPrincipal seedAccount(UUID tenant, String number, String name, Set<String> roles) {
        UUID employee = seedEmployee(tenant, number, name, LocalDate.of(2025, 1, 1), null);
        UUID account = UUID.randomUUID();
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, account, employee, account + "@example.test", HASH);
        for (String role : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)",
                tenant, account, role);
        return new TnaPrincipal(tenant, account, employee, 1, roles, Instant.now());
    }

    private UUID seedEmployee(UUID tenant, String number, String name, LocalDate joined, LocalDate left) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,left_on) VALUES (?,?,?,?,?,?)",
                tenant, id, number, name, joined, left);
        return id;
    }

    private UUID seedExit(TnaPrincipal admin, UUID employee, String name, LocalDate joined, LocalDate left) {
        UUID settlement = UUID.randomUUID();
        var snapshot = Map.ofEntries(Map.entry("employeeId", employee), Map.entry("employeeNo", EMPLOYEE_NO),
                Map.entry("employeeName", name), Map.entry("joinedOn", joined.toString()), Map.entry("leftOn", left.toString()),
                Map.entry("settlementId", settlement), Map.entry("balanceDays", 0), Map.entry("settlementDays", 0),
                Map.entry("rows", List.of()), Map.entry("missingMonths", List.of()), Map.entry("blockers", List.of()),
                Map.entry("priorHistoryReviewRequired", false), Map.entry("canPost", false), Map.entry("reason", "합성 퇴사 정산"));
        db.update("""
                INSERT INTO tna.leave_exit_settlement(tenant_id,employee_id,id,left_on,settlement_days,reason,prior_history_confirmed,created_by,snapshot)
                VALUES (?,?,?,?,0,'합성 퇴사 정산',true,?,CAST(? AS jsonb))
                """, admin.tenantId(), employee, settlement, left, admin.accountId(), JSON.writeValueAsString(snapshot));
        return settlement;
    }

    private void seedClosure(TnaPrincipal admin, YearMonth month, boolean modern) {
        db.update("""
                INSERT INTO tna.attendance_month_closure(tenant_id,id,month_start,version,status,reason,actor_account_id,actor_name,
                    export_at_close,paid_leave_snapshot)
                VALUES (?,?,?,1,'CLOSED','합성 월 마감',?,'합성 담당자',?,CAST(? AS jsonb))
                """, admin.tenantId(), UUID.randomUUID(), month.atDay(1), admin.accountId(), modern, modern ? "[]" : null);
    }

    private void seedResult(TnaPrincipal admin, UUID employee, LocalDate day, Long actual) {
        UUID tenant = admin.tenantId(), run = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.calculation_run(tenant_id,id,employee_id,requested_by,from_date,to_date,expanded_from,expanded_to,engine_version)
                VALUES (?,?,?,?,?,?,?,?,'CALC-4')
                """, tenant, run, employee, admin.accountId(), day, day, day, day);
        db.update("""
                INSERT INTO tna.day_result(tenant_id,id,run_id,employee_id,work_date,result_revision,input_revision,review_revision,
                    source_fingerprint,rule_version,status,leave_days,reason_codes,input_refs,actual_work_millis,approved_overtime_millis)
                VALUES (?,?,?,?,?,1,1,0,repeat('a',64),'CALC-4',?,0,'[]','[]',?,0)
                """, tenant, UUID.randomUUID(), run, employee, day, actual == null ? "REVIEW_REQUIRED" : "CALCULATED", actual);
    }

    private void assignDepartment(TnaPrincipal admin, UUID employee, String code, LocalDate from, LocalDate to) {
        UUID tenant = admin.tenantId(), actor = admin.accountId(), department = UUID.randomUUID();
        db.update("INSERT INTO tna.organization(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,?,?,?,?)",
                tenant, department, code, code, actor, actor);
        db.update("""
                INSERT INTO tna.employee_assignment(tenant_id,id,employee_id,organization_id,valid_from,valid_to,reason,created_by,updated_by)
                VALUES (?,?,?,?,?,?,'합성 소속 이동',?,?)
                """, tenant, UUID.randomUUID(), employee, department, from, to, actor, actor);
    }

    private void seedRestDays(TnaPrincipal admin, UUID employee, LocalDate from, LocalDate through) {
        UUID tenant = admin.tenantId(), actor = admin.accountId(), template = UUID.randomUUID();
        UUID schedule = UUID.randomUUID(), calendar = UUID.randomUUID();
        db.update("INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,'OFF','합성 휴무',?,?)",
                tenant, template, actor, actor);
        db.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES (?,?,?,1,?,'합성 휴무',?)",
                tenant, schedule, template, from, actor);
        db.update("INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday) SELECT ?,?,n,false FROM generate_series(1,7) n",
                tenant, schedule);
        db.update("""
                INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,valid_from,reason,created_by,updated_by)
                VALUES (?,?,?,?,?,'합성 휴무 배정',?,?)
                """, tenant, UUID.randomUUID(), employee, schedule, from, actor, actor);
        db.update("INSERT INTO tna.calendar_version(tenant_id,id,revision,valid_from,valid_to,reason,created_by) VALUES (?,?,1,?,?,'합성 달력',?)",
                tenant, calendar, from, through.plusDays(1), actor);
        db.update("""
                INSERT INTO tna.calendar_day(tenant_id,version_id,work_date,kind,name,basis)
                SELECT ?,?,d::date,'NON_WORKDAY','휴무일','합성 달력'
                FROM generate_series(CAST(? AS date),CAST(? AS date),interval '1 day') d
                """, tenant, calendar, from, through);
    }
}
