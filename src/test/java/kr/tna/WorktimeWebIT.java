package kr.tna;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
@SpringBootTest @AutoConfigureMockMvc
class WorktimeWebIT {
    static final String PASSWORD="Synthetic reports web 43!";@Autowired MockMvc mvc;
    @DynamicPropertySource static void database(DynamicPropertyRegistry r){var d=DatabaseFixture.start();r.add("spring.datasource.url",d::jdbcUrl);r.add("spring.datasource.username",()->DatabaseFixture.APP_USER);r.add("spring.datasource.password",()->DatabaseFixture.APP_PASSWORD);r.add("tna.auth.url",d::jdbcUrl);r.add("tna.auth.username",()->DatabaseFixture.AUTH_USER);r.add("tna.auth.password",()->DatabaseFixture.AUTH_PASSWORD);}
    @BeforeEach void seed(){var d=DatabaseFixture.start();d.seedIdentity(kr.tna.common.auth.PasswordPolicy.passwordEncoder().encode(PASSWORD));new JdbcTemplate(d.adminDataSource()).update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,'ATTENDANCE_ADMIN')",DatabaseFixture.TENANT_A,DatabaseFixture.ACCOUNT_A);}
    @Test void managerCanOpenMonthlyReviewAndPolicyForms() throws Exception{var s=login(true);mvc.perform(get("/admin/attendance").session(s)).andExpect(status().isOk()).andExpect(ReactPageAssertions.page());mvc.perform(get("/admin/work-policies").session(s)).andExpect(status().isOk());}
    @Test void selectiveSettlementReadsStayWithinTheCurrentEmployeeCompanyAndRole() throws Exception {
        var employee = login(false);
        var admin = login(true);
        String path = "/admin/attendance/month-close/selective-settlements";
        mvc.perform(get("/worktime/selective-settlements").session(employee).param("month","2024-03")
                .param("employeeId", DatabaseFixture.EMPLOYEE_A.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.employeeId").value(DatabaseFixture.EMPLOYEE_B.toString()))
                .andExpect(jsonPath("$.periods").isEmpty());
        mvc.perform(get(path).session(employee).param("month","2024-03").param("employeeId",DatabaseFixture.EMPLOYEE_B.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).session(admin).param("month","2024-03").param("employeeId",DatabaseFixture.EMPLOYEE_B.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).session(admin).param("month","2024-03").param("employeeId",DatabaseFixture.EMPLOYEE_A.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.employeeId").value(DatabaseFixture.EMPLOYEE_A.toString()));
        mvc.perform(get(path).session(admin).param("month","2024-03")).andExpect(status().isBadRequest());
        mvc.perform(get("/worktime/selective-settlements").session(employee).param("month","2024-13"))
                .andExpect(status().isUnprocessableEntity());
    }
    @Test void employeeCanReadOwnMonthButCannotCalculateExportOrReadAudit() throws Exception{var s=login(false);mvc.perform(get("/me/worktime").session(s)).andExpect(status().isOk());for(String p:java.util.List.of("/admin/attendance","/admin/audit","/admin/work-policies"))mvc.perform(get(p).session(s)).andExpect(status().isForbidden());mvc.perform(post("/admin/calculations").session(s).with(csrf())).andExpect(status().isForbidden());}
    @Test void stateChangesRequireCsrfAndMalformedIdentifiersAreSafe() throws Exception{var s=login(true);mvc.perform(post("/admin/calculations").session(s)).andExpect(status().isForbidden());mvc.perform(get("/admin/reports/exports/not-an-id/download").session(s)).andExpect(status().isBadRequest());}
    @Test void cancelledHiringAppointmentIsOutsideDailyMonthlyAndDirectCalculationTargets() throws Exception {
        var session = login(true);
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusMonths(1).withDayOfMonth(10);
        String month = java.time.YearMonth.from(day).toString();
        String previewPath = "/admin/attendance/monthly/preview";
        String all = "{\"month\":\"" + month + "\",\"scope\":\"ALL\"}";
        var before = mvc.perform(post(previewPath).session(session).with(csrf()).contentType("application/json").content(all))
                .andExpect(status().isOk()).andReturn();
        int beforeCount = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(before.getResponse().getContentAsString()).required("employeeCount").intValue();
        UUID cancelled = UUID.randomUUID();
        String number = "X-" + cancelled.toString().substring(0, 8);
        new JdbcTemplate(DatabaseFixture.start().adminDataSource()).update("""
                INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,active,appointment_cancelled)
                VALUES (?,?,?,'취소된 합성 발령',?,false,true)
                """, DatabaseFixture.TENANT_A, cancelled, number, day);
        mvc.perform(post(previewPath).session(session).with(csrf()).contentType("application/json").content(all))
                .andExpect(status().isOk()).andExpect(jsonPath("$.employeeCount").value(beforeCount));
        String exact = "{\"month\":\"" + month + "\",\"scope\":\"EMPLOYEE\",\"employeeNo\":\"" + number + "\"}";
        mvc.perform(post(previewPath).session(session).with(csrf()).contentType("application/json").content(exact))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/admin/attendance/daily").session(session).param("date", day.toString()).param("q", number))
                .andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/dailyWorkManagement/rows", java.util.List.of()));
        mvc.perform(get("/company/attendance").session(session).param("month", month).param("q", number))
                .andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/companyAttendance/employees", java.util.List.of()));
        mvc.perform(get("/admin/attendance").session(session).param("month", month).param("employeeId", cancelled.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/admin/calculations").session(session).with(csrf()).param("employeeId", cancelled.toString())
                        .param("from", day.toString()).param("to", day.toString()).param("reason", "취소 발령 차단 검증")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }
    @Test void monthlyCalculationPersistsResultsAndReplaysTheSameReceipt() throws Exception {
        var session = login(true);
        var month = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Seoul")).minusMonths(1);
        var employee = UUID.randomUUID();
        String number = "B-" + employee.toString().substring(0, 8);
        var jdbc = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        jdbc.update("""
                INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,active)
                VALUES (?,?,?,'월 집계 합성 사원',?,true)
                """, DatabaseFixture.TENANT_A, employee, number, month.atDay(1));
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var selection = json.createObjectNode().put("month", month.toString()).put("scope", "EMPLOYEE").put("employeeNo", number);
        String path = "/admin/attendance/monthly";
        var preview = mvc.perform(post(path + "/preview").session(session).with(csrf())
                        .contentType("application/json").content(json.writeValueAsString(selection)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.employeeCount").value(1)).andReturn();
        var token = json.readTree(preview.getResponse().getContentAsString()).required("previewToken").asText();
        String command = json.writeValueAsString(selection.put("previewToken", token).put("commandId", UUID.randomUUID().toString()));
        var first = mvc.perform(post(path).session(session).with(csrf()).contentType("application/json").content(command))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkedDayCount").value(month.lengthOfMonth()))
                .andExpect(jsonPath("$.dayCount").value(month.lengthOfMonth())).andReturn();
        mvc.perform(post(path).session(session).with(csrf()).contentType("application/json").content(command))
                .andExpect(status().isOk()).andExpect(content().json(first.getResponse().getContentAsString()));
        org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM tna.calculation_run WHERE tenant_id=? AND employee_id=? AND status='COMPLETED'
                """, Integer.class, DatabaseFixture.TENANT_A, employee));
        org.junit.jupiter.api.Assertions.assertEquals(month.lengthOfMonth(), jdbc.queryForObject("""
                SELECT count(*) FROM tna.day_result WHERE tenant_id=? AND employee_id=? AND work_date BETWEEN ? AND ?
                """, Integer.class, DatabaseFixture.TENANT_A, employee, month.atDay(1), month.atEndOfMonth()));
    }
    @Test void calculationAndReviewExportReturnAuthorizedXlsx() throws Exception {
        var session=login(true);var from=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(1);var to=from.plusDays(1);
        mvc.perform(post("/admin/calculations").session(session).with(csrf()).param("employeeId",DatabaseFixture.EMPLOYEE_A.toString()).param("from",from.toString()).param("to",to.toString()).param("reason","합성 웹 재집계").param("commandId",UUID.randomUUID().toString())).andExpect(status().isSeeOther());
        var prepared=mvc.perform(post("/admin/reports/exports").session(session).with(csrf()).param("employeeId",DatabaseFixture.EMPLOYEE_A.toString()).param("from",from.toString()).param("to",to.toString()).param("reason","합성 검토용 출력").param("commandId",UUID.randomUUID().toString())).andExpect(status().isSeeOther()).andReturn();
        String url=prepared.getResponse().getRedirectedUrl();org.junit.jupiter.api.Assertions.assertNotNull(url);
        mvc.perform(get(url).session(session)).andExpect(status().isOk()).andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).andExpect(header().string("Cache-Control",containsString("no-store"))).andExpect(r->{var bytes=r.getResponse().getContentAsByteArray();org.junit.jupiter.api.Assertions.assertEquals('P',bytes[0]);org.junit.jupiter.api.Assertions.assertEquals('K',bytes[1]);});
        mvc.perform(get(url).session(login(false))).andExpect(status().isForbidden());
    }
    @Test void weeklyRangesSupplyTheHalfOpenBoundaryForInclusiveClientDisplay() throws Exception {
        mvc.perform(get("/me/worktime").session(login(false)).param("month","2026-10"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/overview/weeks/0/from", "2026-09-28"))
                .andExpect(ReactPageAssertions.data("/overview/weeks/0/to", "2026-10-05"));
    }
    @Test void checkoutRecalculationReturnsToTheSameDateAndSafeListConditions() throws Exception {
        var session = login(true);
        var date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(1);
        var employee = DatabaseFixture.EMPLOYEE_A.toString();
        var back = "/company/attendance?view=checkout&date=" + date + "&q=A%26B&status=ALL&page=2";
        mvc.perform(get("/admin/attendance").session(session).param("employeeId", employee)
                .param("month", date.toString().substring(0, 7)).param("workDate", date.toString()).param("returnTo", back))
                .andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/checkoutWorkDate", date.toString()))
                .andExpect(ReactPageAssertions.data("/checkoutReturnTo", back));
        var attempt = post("/admin/calculations").session(session).with(csrf())
                .param("employeeId", employee).param("from", date.toString()).param("to", date.toString())
                .param("reason", "합성 누락일 재집계").param("commandId", UUID.randomUUID().toString());
        mvc.perform(attempt.param("returnTo", back)).andExpect(status().isSeeOther())
                .andExpect(redirectedUrlPattern("/admin/attendance?employeeId=*&month=*&workDate=*&returnTo=*"));
        mvc.perform(get("/admin/attendance").session(session).param("employeeId", employee)
                .param("month", date.toString().substring(0, 7)).param("workDate", date.toString()).param("returnTo", "//other.test"))
                .andExpect(status().isOk()).andExpect(result -> org.junit.jupiter.api.Assertions.assertTrue(
                        ReactPageAssertions.envelope(result).at("/data/checkoutReturnTo").isMissingNode()));
    }
    @Test void monthEndReviewReturnsToTheSelectedMonthAndPageAfterRecalculation() throws Exception {
        var session = login(true);
        var date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(2);
        String month = java.time.YearMonth.from(date).toString();
        String back = "/company/attendance?view=month-end&month=" + month + "&q=E001&reason=STALE&page=1";
        String employee = DatabaseFixture.EMPLOYEE_A.toString();
        mvc.perform(get("/admin/attendance").session(session).param("employeeId",employee)
                .param("month",month).param("workDate",date.toString()).param("returnTo",back))
                .andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/checkoutReturnTo",back));
        mvc.perform(post("/admin/calculations").session(session).with(csrf())
                .param("employeeId",employee).param("from",date.toString()).param("to",date.toString())
                .param("reason","월말 확인").param("commandId",UUID.randomUUID().toString()).param("returnTo",back))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrlPattern("/admin/attendance?employeeId=*&month=*&workDate=*&returnTo=*"));
        mvc.perform(get("/admin/attendance").session(session).param("employeeId",employee).param("month",month)
                .param("workDate",date.toString()).param("returnTo",back + "&month=2000-01"))
                .andExpect(status().isOk()).andExpect(result -> org.junit.jupiter.api.Assertions.assertTrue(
                        ReactPageAssertions.envelope(result).at("/data/checkoutReturnTo").isMissingNode()));
    }
    private MockHttpSession login(boolean admin) throws Exception{return (MockHttpSession)mvc.perform(post("/login").with(csrf()).param("companyCode",admin?DatabaseFixture.COMPANY_A:DatabaseFixture.COMPANY_B).param("email",DatabaseFixture.EMAIL).param("password",PASSWORD)).andExpect(redirectedUrl("/me/home")).andReturn().getRequest().getSession(false);}
}
