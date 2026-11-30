package kr.tna;

import static kr.tna.MonthCloseExportIT.as;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.TenantTransactions;
import kr.tna.common.web.ReactPageViewResolver;
import kr.tna.console.OperatorSecurityConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"tna.operator.enabled=true", "tna.notification-mail.enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PayrollHandoffAuthorizationIT {
    private static final String ADMIN = "/admin/payroll/handoffs";
    private static final String INBOX = "/payroll/handoffs";
    private static final String PAGE = ReactPageViewResolver.MEDIA_TYPE;
    private static final MediaType PAGE_FALLBACK = MediaType.parseMediaType(PAGE + ";q=0.8");
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final String MONTH = "2024-03";
    private static final LocalDate FIRST = LocalDate.of(2024, 3, 1);
    private static final String PASSWORD = "Synthetic payroll boundary password 63!";
    private static final String HASH = PasswordPolicy.passwordEncoder().encode(PASSWORD);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mvc;
    @Autowired TenantTransactions transactions;
    @Autowired @Qualifier("dataSource") HikariDataSource pool;
    private JdbcTemplate admin;
    private JdbcTemplate app;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        var fixture = DatabaseFixture.start();
        properties.add("spring.datasource.url", fixture::jdbcUrl);
        properties.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        properties.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        properties.add("tna.auth.url", fixture::jdbcUrl);
        properties.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        properties.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
        properties.add("tna.operator.url", fixture::jdbcUrl);
        properties.add("tna.operator.password", () -> "synthetic-operator-db-password-only");
    }

    @BeforeEach
    void preparePool() {
        // The application creates its own Hikari pool. Boot's Hikari properties do not bind to it.
        pool.setMaximumPoolSize(1);
        pool.getHikariPoolMXBean().softEvictConnections();
        admin = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        app = new JdbcTemplate(pool);
    }

    @Test
    void employeeApproverRepresentativeAndSeparatelyAuthenticatedOperatorCannotReadPayroll() throws Exception {
        var company = company("권한 경계");
        var id = publish(company);
        assertEquals(id.toString(), inbox(company.reviewer()).at("/rows/0/id").asString());

        for (var roles : List.of(Set.of("EMPLOYEE"), Set.of("EMPLOYEE", "APPROVER"),
                Set.of("EMPLOYEE", "COMPANY_REPRESENTATIVE"))) {
            var account = account(company.tenant(), "급여 미부여 합성 사원", roles);
            for (var route : reviewRoutes(id)) {
                mvc.perform(get(route).accept(PAGE).with(as(account))).andExpect(status().isForbidden());
            }
        }

        var operator = operatorLogin();
        assertNotNull(operator.getAttribute(OperatorSecurityConfiguration.CONTEXT_KEY));
        assertNull(operator.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
        mvc.perform(get("/operator/tenants").accept(PAGE).session(operator)).andExpect(status().isOk());
        for (var route : reviewRoutes(id)) {
            mvc.perform(get(route).accept(PAGE).session(operator))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.data.status").value(401));
        }
    }

    @Test
    void departureInvalidatesAnExistingPayrollSessionEvenWhenTheRoleAndAuthVersionRemain() throws Exception {
        var company = company("퇴사 경계");
        var id = publish(company);
        var reviewer = company.reviewer();
        var session = (MockHttpSession) mvc.perform(login(reviewer)).andExpect(redirectedUrl("/me/home"))
                .andReturn().getRequest().getSession(false);
        assertNotNull(session);
        mvc.perform(get(INBOX + "/" + id).accept(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payrollDetail.handoff.id").value(id.toString()));

        assertEquals(1, admin.update("UPDATE tna.employee SET left_on=? WHERE tenant_id=? AND id=?",
                FIRST.plusMonths(1), company.tenant(), reviewer.employeeId()));
        assertEquals(reviewer.authVersion(), admin.queryForObject(
                "SELECT auth_version FROM tna.tenant_account WHERE tenant_id=? AND id=?", Long.class,
                company.tenant(), reviewer.accountId()));
        assertEquals(Boolean.TRUE, admin.queryForObject("""
                SELECT active FROM tna.role_grant WHERE tenant_id=? AND account_id=? AND role='PAYROLL_REVIEWER'
                """, Boolean.class, company.tenant(), reviewer.accountId()));

        mvc.perform(get(INBOX + "/" + id).accept(PAGE).session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.status").value(401));
        assertTrue(session.isInvalid());
        mvc.perform(login(reviewer).accept(PAGE)).andExpect(status().isUnauthorized());
    }

    @Test
    void missingCsrfReturnsAJson403ForBothMutationsWithoutChangingTheHandoff() throws Exception {
        var company = company("CSRF 경계");
        var form = publishInput(company);
        var deniedPublish = mvc.perform(command(ADMIN, form).with(as(company.publisher())));
        assertEquals(0, count("SELECT count(*) FROM tna.payroll_handoff WHERE tenant_id=?", company.tenant()));
        assertNoAudit(company.tenant(), (UUID) form.get("commandId"));

        var id = performPublish(company, form);
        var ackForm = acknowledgeInput();
        String ackRoute = INBOX + "/" + id + "/ack";
        var deniedAck = mvc.perform(command(ackRoute, ackForm).with(as(company.reviewer())));
        assertEquals(0, count("SELECT count(*) FROM tna.payroll_handoff_ack WHERE tenant_id=?", company.tenant()));
        assertNoAudit(company.tenant(), (UUID) ackForm.get("commandId"));
        assertAll(() -> forbiddenJson(deniedPublish), () -> forbiddenJson(deniedAck));

        mvc.perform(command(ackRoute, ackForm).with(as(company.reviewer())).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receivedBy").value(company.reviewer().accountId().toString()));
    }

    @Test
    void wrongRoleReturnsAJson403ForBothMutationsAndTheWorkbook() throws Exception {
        var company = company("명령 권한 경계");
        var form = publishInput(company);
        var deniedPublish = mvc.perform(command(ADMIN, form).with(as(company.reviewer())).with(csrf().asHeader()));
        assertEquals(0, count("SELECT count(*) FROM tna.payroll_handoff WHERE tenant_id=?", company.tenant()));
        assertNoAudit(company.tenant(), (UUID) form.get("commandId"));

        var id = performPublish(company, form);
        var ackForm = acknowledgeInput();
        var deniedAck = mvc.perform(command(INBOX + "/" + id + "/ack", ackForm)
                .with(as(company.publisher())).with(csrf().asHeader()));
        var deniedExport = mvc.perform(get(INBOX + "/" + id + "/export")
                .accept(XLSX, MediaType.parseMediaType("application/json;q=0.9"), PAGE_FALLBACK).with(as(company.publisher())));
        assertEquals(0, count("SELECT count(*) FROM tna.payroll_handoff_ack WHERE tenant_id=?", company.tenant()));
        assertNoAudit(company.tenant(), (UUID) ackForm.get("commandId"));
        assertEquals(0, count("""
                SELECT count(*) FROM tna.org_audit_event
                WHERE tenant_id=? AND target_id=? AND action='PAYROLL_HANDOFF_EXPORT'
                """, company.tenant(), id));
        assertAll(() -> forbiddenJson(deniedPublish), () -> forbiddenJson(deniedAck), () -> forbiddenJson(deniedExport));
    }

    @Test
    void onePhysicalConnectionServesAlternatingTenantHttpReadsAndReturnsWithoutTenantContext() throws Exception {
        var first = company("연결 재사용 A");
        var second = company("연결 재사용 B");
        var firstId = publish(first);
        var secondId = publish(second);
        assertEquals(1, pool.getMaximumPoolSize());
        int pid = app.queryForObject("SELECT pg_backend_pid()", Integer.class);
        assertUnscoped(pid);

        for (var company : List.of(first, second, first)) {
            UUID own = company.equals(first) ? firstId : secondId;
            var inbox = inbox(company.reviewer());
            assertEquals(1, inbox.path("rows").size());
            assertEquals(own.toString(), inbox.at("/rows/0/id").asString());
            assertUnscoped(pid);

            mvc.perform(get(INBOX + "/" + own).accept(PAGE).with(as(company.reviewer())))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.payrollDetail.handoff.id").value(own.toString()))
                    .andExpect(jsonPath("$.data.payrollDetail.attendance.length()").value(1))
                    .andExpect(jsonPath("$.data.payrollDetail.attendance[0].employeeName").value(company.workerName()));
            assertUnscoped(pid);

            transactions.execute(company.tenant(), () -> {
                assertEquals(pid, app.queryForObject("SELECT pg_backend_pid()", Integer.class));
                assertEquals(company.tenant().toString(),
                        app.queryForObject("SELECT current_setting('app.tenant_id',true)", String.class));
                assertEquals(List.of(own), app.queryForList("SELECT id FROM tna.payroll_handoff", UUID.class));
                return null;
            });
            assertUnscoped(pid);
        }
    }

    private static List<String> reviewRoutes(UUID id) {
        return List.of(INBOX, INBOX + "/" + id, INBOX + "/" + id + "/export");
    }

    private void assertUnscoped(int pid) {
        assertEquals(pid, app.queryForObject("SELECT pg_backend_pid()", Integer.class));
        assertEquals(1, pool.getHikariPoolMXBean().getTotalConnections());
        assertEquals(DatabaseFixture.APP_USER, app.queryForObject("SELECT current_user", String.class));
        assertNull(app.queryForObject("SELECT nullif(current_setting('app.tenant_id',true),'')", String.class));
        assertEquals(List.of(), app.queryForList("SELECT id FROM tna.payroll_handoff", UUID.class));
    }

    private static MockHttpServletRequestBuilder command(String route, Map<String, Object> body) {
        return post(route).contentType(APPLICATION_JSON).accept(APPLICATION_JSON, MediaType.parseMediaType(PAGE + ";q=0.9"))
                .content(JSON.writeValueAsString(body));
    }

    private static void forbiddenJson(ResultActions response) throws Exception {
        response.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.message").isString()).andExpect(jsonPath("$.message").isNotEmpty());
    }

    private static Map<String, Object> acknowledgeInput() {
        return Map.of("expectedRevision", 1, "commandId", UUID.randomUUID());
    }

    private MockHttpServletRequestBuilder login(TnaPrincipal account) {
        return post("/login").with(csrf()).param("companyCode", companyCode(account.tenantId()))
                .param("email", email(account.accountId())).param("password", PASSWORD);
    }

    private MockHttpSession operatorLogin() throws Exception {
        UUID id = UUID.randomUUID();
        String login = "payroll-operator-" + id;
        admin.update("INSERT INTO platform.operator_account(id,login_id,password_hash) VALUES (?,?,?)", id, login, HASH);
        var session = (MockHttpSession) mvc.perform(post("/operator/login").with(csrf())
                .param("loginId", login).param("password", PASSWORD)).andExpect(redirectedUrl("/operator/tenants"))
                .andReturn().getRequest().getSession(false);
        assertNotNull(session);
        return session;
    }

    private JsonNode inbox(TnaPrincipal reviewer) throws Exception {
        return ReactPageAssertions.envelope(mvc.perform(get(INBOX).accept(PAGE).param("month", MONTH).with(as(reviewer)))
                .andExpect(status().isOk()).andReturn()).at("/data/payrollList");
    }

    private Map<String, Object> publishInput(Company company) throws Exception {
        var preview = ReactPageAssertions.envelope(mvc.perform(get(ADMIN).accept(PAGE).param("month", MONTH)
                .with(as(company.publisher()))).andExpect(status().isOk()).andReturn()).at("/data/payrollPreview");
        assertTrue(preview.required("blockers").isEmpty(), preview.toString());
        return Map.of("month", MONTH, "closureVersion", 1, "previewToken", preview.required("previewToken").asString(),
                "commandId", UUID.randomUUID());
    }

    private UUID publish(Company company) throws Exception {
        return performPublish(company, publishInput(company));
    }

    private UUID performPublish(Company company, Map<String, Object> form) throws Exception {
        var response = mvc.perform(command(ADMIN, form).with(as(company.publisher())).with(csrf().asHeader()))
                .andExpect(status().isOk()).andReturn().getResponse();
        return UUID.fromString(JSON.readTree(response.getContentAsByteArray()).required("id").asString());
    }

    private void assertNoAudit(UUID tenant, UUID commandId) {
        assertEquals(0, count("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?", tenant, commandId));
    }

    private int count(String sql, Object... arguments) {
        return admin.queryForObject(sql, Integer.class, arguments);
    }

    private Company company(String label) {
        UUID tenant = UUID.randomUUID(), close = UUID.randomUUID();
        admin.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,?)",
                tenant, companyCode(tenant), "합성 급여 회사 " + label);
        var publisher = account(tenant, "합성 급여 발행자", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
        var reviewer = account(tenant, "합성 급여 수신자", Set.of("EMPLOYEE", "PAYROLL_REVIEWER"));
        // The named accounts join after the example month. Seed only its frozen input for these security tests.
        admin.update("""
                INSERT INTO tna.attendance_month_closure(tenant_id,id,month_start,version,status,reason,
                    actor_account_id,actor_name,paid_leave_snapshot)
                VALUES (?,?,?,1,'CLOSED','합성 마감',?,'합성 급여 발행자','[]'::jsonb)
                """, tenant, close, FIRST, publisher.accountId());
        String workerName = "합성 근태 사원 " + label;
        UUID worker = employee(tenant, "AUTH-SNAPSHOT", workerName, FIRST);
        admin.update("""
                INSERT INTO tna.attendance_month_export_row(tenant_id,closure_id,employee_id,employee_no,employee_name,
                    employed_days,worked_days,actual_millis,leave_days,payroll_captured,approved_overtime_millis,
                    night_work_millis,holiday_work_millis,late_count,late_millis,early_leave_count,early_leave_millis,absence_days)
                VALUES (?,?,?,'AUTH-SNAPSHOT',?,31,1,28800000,0,true,0,0,0,0,0,0,0,0)
                """, tenant, close, worker, workerName);
        return new Company(tenant, publisher, reviewer, workerName);
    }

    private TnaPrincipal account(UUID tenant, String name, Set<String> roles) {
        UUID id = UUID.randomUUID();
        UUID employee = employee(tenant, id.toString(), name, FIRST.plusMonths(1));
        admin.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, id, employee, email(id), HASH);
        for (String role : roles) {
            admin.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, id, role);
        }
        return new TnaPrincipal(tenant, id, employee, 1, roles, Instant.now());
    }

    private UUID employee(UUID tenant, String number, String name, LocalDate joined) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                tenant, id, number, name, joined);
        return id;
    }

    private static String companyCode(UUID id) {
        return "PAY-AUTH-" + id.toString().toUpperCase(java.util.Locale.ROOT);
    }

    private static String email(UUID id) {
        return id + "@example.test";
    }

    private record Company(UUID tenant, TnaPrincipal publisher, TnaPrincipal reviewer, String workerName) { }
}
