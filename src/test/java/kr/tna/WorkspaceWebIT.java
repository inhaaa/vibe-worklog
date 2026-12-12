package kr.tna;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import kr.tna.clock.ClockData.DaySnapshot;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgException;
import kr.tna.workspace.WorkspaceTeamAttendance;
import kr.tna.workspace.WorkspaceAnniversaries;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class WorkspaceWebIT {
    private static final String PASSWORD = "Synthetic workspace web 43!";
    private static final String HASH = PasswordPolicy.passwordEncoder().encode(PASSWORD);
    private static final AtomicInteger ADDRESS = new AtomicInteger();
    private String remoteAddress;
    private UUID tenantId, employeeId, accountId;
    private String companyCode;
    @Autowired MockMvc mvc;
    @Autowired WorkspaceTeamAttendance teamAttendance;
    @Autowired @Qualifier("dataSource") DataSource applicationSource;
    @Autowired WorkspaceAnniversaries anniversaries;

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
    void identities() {
        var db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        tenantId = UUID.randomUUID();
        employeeId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        companyCode = ("WORKSPACE-" + tenantId).toUpperCase(java.util.Locale.ROOT);
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,?)",
                tenantId, companyCode, "합성 워크스페이스 회사");
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,DATE '2026-01-01')",
                tenantId, employeeId, "WORKSPACE-1", "합성 워크스페이스 직원");
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenantId, accountId, employeeId, "workspace@example.test", HASH);
        db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,'EMPLOYEE')",
                tenantId, accountId);
        remoteAddress = "198.18.1." + ADDRESS.incrementAndGet();
    }

    @Test
    void attendanceUsesWorkspaceShellAndKeepsExistingAttendanceForms() throws Exception {
        mvc.perform(get("/me/attendance").session(login()))
                .andExpect(status().isOk()).andExpect(view().name("clock/history"))
                .andExpect(model().attributeExists("day", "eventTimes", "inCommand", "outCommand", "today", "isToday"))
                .andExpect(model().attributeDoesNotExist("confirmationForm"))
                .andExpect(ReactPageAssertions.page())
                .andExpect(ReactPageAssertions.dataPresent("/inCommand"))
                .andExpect(ReactPageAssertions.dataPresent("/inCommand"))
                .andExpect(ReactPageAssertions.dataPresent("/outCommand"))
                .andExpect(ReactPageAssertions.csrf())
                .andExpect(ReactPageAssertions.page());
    }

    @Test
    void attendanceDoesNotReplaceUnregisteredFactsWithMockupNumbers() throws Exception {
        mvc.perform(get("/me/attendance").session(login()))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.page())
                .andExpect(content().string(not(containsString("32시간"))))
                .andExpect(content().string(not(containsString("남은 연차 8일"))));
    }

    @Test
    void homeWeekStartsOnSundayAndAnUnassignedScheduleHasNoTotal() throws Exception {
        var result = mvc.perform(get("/me/home").session(login())).andExpect(status().isOk()).andReturn();
        var home = ReactPageAssertions.envelope(result).at("/data/workspaceHome");
        var today = LocalDate.parse(home.at("/today/snapshot/workDate").asString());
        var sunday = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SUNDAY));
        assertEquals(7, home.path("week").size());
        assertEquals(sunday.toString(), home.at("/week/0/snapshot/workDate").asString());
        assertEquals(sunday.plusDays(6).toString(), home.at("/week/6/snapshot/workDate").asString());
        assertTrue(home.path("weeklyScheduledMinutes").isNull());
    }

    @Test
    void teamReadRejectsMissingRoleAndForgedTenantAndReleasesTheTenantContext() {
        var now = java.time.Instant.now();
        var today = now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
        var staff = new TnaPrincipal(tenantId, accountId, employeeId, 1L, Set.of("EMPLOYEE"), now);
        var withoutRole = new TnaPrincipal(tenantId, accountId, employeeId, 1L, Set.of(), now);
        var otherTenant = new TnaPrincipal(DatabaseFixture.TENANT_B, accountId, employeeId, 1L, staff.roles(), now);
        var app = new JdbcTemplate(applicationSource);
        for (var invalid : java.util.List.of(withoutRole, otherTenant)) {
            assertEquals(403, assertThrows(OrgException.class, () -> teamAttendance.forHome(invalid, today)).status());
            assertNull(app.queryForObject("SELECT nullif(current_setting('app.tenant_id',true),'')", String.class));
            assertTrue(teamAttendance.forHome(staff, today).entries().isEmpty());
            assertEquals(0, app.queryForObject("SELECT count(*) FROM tna.employee", Integer.class));
        }
    }

    @Test
    void homeTeamIsLimitedToCurrentDirectOrganizationAndLiveReadAuthority() throws Exception {
        var now = java.time.Instant.now();
        var today = now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
        var ordinary = new TnaPrincipal(tenantId, accountId, employeeId, 1L, Set.of("EMPLOYEE"), now);
        var approver = new TnaPrincipal(tenantId, accountId, employeeId, 1L, Set.of("EMPLOYEE", "APPROVER"), now);
        assertTrue(teamAttendance.forHome(ordinary, today).entries().isEmpty());

        var db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        UUID team = organization(db, "TEAM", null), child = organization(db, "CHILD", team);
        assign(db, employeeId, team, today.minusDays(4), null);
        UUID peer = teamEmployee(db, "TEAM-2", "같은 팀원", today);
        UUID childEmployee = teamEmployee(db, "CHILD-1", "하위 조직 직원", today);
        assign(db, peer, team, today, null);
        assign(db, childEmployee, child, today, null);
        assign(db, teamEmployee(db, "PAST-1", "이전 팀원", today.minusDays(5)), team, today.minusDays(4), today);
        assign(db, teamEmployee(db, "FUTURE-1", "미래 발령 직원", today), team, today.plusDays(1), null);

        var result = teamAttendance.forHome(ordinary, today);
        assertEquals(Set.of("합성 워크스페이스 직원", "같은 팀원"), result.entries().stream()
                .map(WorkspaceTeamAttendance.Entry::employeeName).collect(java.util.stream.Collectors.toSet()));
        var json = tools.jackson.databind.json.JsonMapper.builder().build().valueToTree(result);
        assertEquals(4, json.at("/entries/0").size());
        assertTrue(json.at("/entries/0/employeeId").isMissingNode());
        assertTrue(json.at("/entries/0/inRecordedAt").isMissingNode());
        var session = login();
        var page = mvc.perform(get("/me/home").session(session)
                        .param("tenantId", DatabaseFixture.TENANT_B.toString())
                        .param("employeeId", childEmployee.toString()).param("organizationId", child.toString()))
                .andExpect(status().isOk()).andReturn();
        assertEquals(json, ReactPageAssertions.envelope(page).at("/data/homeTeamAttendance"));
        mvc.perform(get("/company/attendance").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/attendance").session(session)).andExpect(status().isForbidden());

        db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,'APPROVER')", tenantId, accountId);
        assertEquals(result, teamAttendance.forHome(approver, today));
        db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,'ATTENDANCE_ADMIN')", tenantId, accountId);
        var admin = new TnaPrincipal(tenantId, accountId, employeeId, 1L, Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), now);
        assertEquals(result, teamAttendance.forHome(admin, today));
        var birthMonth = LocalDate.of(2000, today.getMonth(), 1);
        var matchingBirthday = birthMonth.withDayOfMonth(birthMonth.lengthOfMonth());
        var anotherMonthBirthday = birthMonth.plusMonths(1);
        var anotherMonthPeer = teamEmployee(db, "NEXT-MONTH", "다른 달 생일 직원", today);
        assign(db, anotherMonthPeer, team, today, null);
        for (var birthdayEmployee : java.util.List.of(employeeId, peer, childEmployee, anotherMonthPeer)) {
            db.update("INSERT INTO tna.employee_personnel(tenant_id,employee_id,birth_date,version,updated_by) VALUES (?,?,?,1,?)",
                    tenantId, birthdayEmployee,
                    birthdayEmployee.equals(anotherMonthPeer) ? anotherMonthBirthday : matchingBirthday, accountId);
        }
        var ownBirthday = new WorkspaceAnniversaries.Entry("합성 워크스페이스 직원",
                MonthDay.from(matchingBirthday).toString().substring(2));
        assertEquals(Set.of("합성 워크스페이스 직원", "같은 팀원"), anniversaries.forHome(admin, today).stream()
                .map(WorkspaceAnniversaries.Entry::employeeName).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.List.of(ownBirthday), anniversaries.forHome(ordinary, today));

        db.update("UPDATE tna.role_grant SET active=false WHERE tenant_id=? AND account_id=? AND role='ATTENDANCE_ADMIN'", tenantId, accountId);
        assertEquals(3, teamAttendance.forHome(admin, today).entries().size());
        assertEquals(java.util.List.of(ownBirthday), anniversaries.forHome(admin, today));
        db.update("UPDATE tna.employee_personnel SET birth_date=? WHERE tenant_id=? AND employee_id=?",
                anotherMonthBirthday, tenantId, employeeId);
        assertTrue(anniversaries.forHome(ordinary, today).isEmpty());
        db.update("UPDATE tna.role_grant SET active=false WHERE tenant_id=? AND account_id=? AND role='EMPLOYEE'", tenantId, accountId);
        assertEquals(403, assertThrows(OrgException.class, () -> teamAttendance.forHome(ordinary, today)).status());
    }

    private UUID organization(JdbcTemplate db, String code, UUID parent) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO tna.organization(tenant_id,id,code,name,parent_id,created_by,updated_by) VALUES (?,?,?,?,?,?,?)",
                tenantId, id, code, code, parent, accountId, accountId);
        return id;
    }

    private UUID teamEmployee(JdbcTemplate db, String number, String name, LocalDate joined) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                tenantId, id, number, name, joined);
        return id;
    }

    private void assign(JdbcTemplate db, UUID employee, UUID organization, LocalDate from, LocalDate to) {
        db.update("""
                INSERT INTO tna.employee_assignment(tenant_id,id,employee_id,organization_id,valid_from,valid_to,reason,created_by,updated_by)
                VALUES (?,?,?,?,?,?,'합성 팀 소속',?,?)
                """, tenantId, UUID.randomUUID(), employee, organization, from, to, accountId, accountId);
    }

    @Test
    void attendanceKeepsUnknownFactsAndSelectedWorkDate() throws Exception {
        var result = mvc.perform(get("/me/attendance").session(login()))
                .andExpect(status().isOk()).andReturn();
        var boot = ReactPageAssertions.envelope(result);
        var day = boot.at("/data/day");
        LocalDate today = (LocalDate) result.getModelAndView().getModel().get("today");
        assertEquals(today.toString(), day.get("workDate").asString());
        assertTrue(day.get("schedule").isNull());
        assertTrue(day.get("confirmation").isNull());
        assertTrue(day.get("events").isEmpty());
        assertTrue(boot.at("/data/isToday").asBoolean());
    }

    @Test
    void attendanceShowsActualRecordedTimesWithoutConfirmingWork() throws Exception {
        var session = login();
        var initial = mvc.perform(get("/me/attendance").session(session))
                .andExpect(status().isOk()).andReturn();
        LocalDate today = (LocalDate) initial.getModelAndView().getModel().get("today");
        var db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        UUID network = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,reason,created_by)
                VALUES (?,?,'127.0.0.1/32'::cidr,'합성 홈 기록 허용망',now(),'합성 회귀 검증',?)
                """, tenantId, network, accountId);
        for (var entry : java.util.List.of(new String[]{"OUT", "18:41"}, new String[]{"IN", "09:17"})) {
            var at = java.sql.Timestamp.from(today.atTime(java.time.LocalTime.parse(entry[1]))
                    .atZone(ZoneId.of("Asia/Seoul")).toInstant());
            db.update("""
                    INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,
                        client_command_id,source,validated_ip,network_id,assigned_work_date)
                    VALUES (?,?,?,?,?,?,?,'IP','127.0.0.1'::inet,?,?)
                    """, tenantId, UUID.randomUUID(), employeeId, entry[0], at, at, UUID.randomUUID(), network, today);
            if (entry[0].equals("OUT")) {
                var partial = mvc.perform(get("/me/attendance").session(session))
                        .andExpect(status().isOk()).andReturn();
                var snapshot = ReactPageAssertions.envelope(partial).at("/data/day");
                assertEquals(1, snapshot.get("effectiveEvents").size());
                assertTrue(snapshot.get("confirmation").isNull());
            }
        }
        var result = mvc.perform(get("/me/attendance").session(session))
                .andExpect(status().isOk()).andReturn();
        var data = ReactPageAssertions.envelope(result).get("data");
        assertTrue(data.at("/inCommand").isMissingNode() && data.at("/outCommand").isMissingNode(), "이미 기록한 구분은 다시 누를 수 없어야 합니다.");
        var home = ReactPageAssertions.envelope(mvc.perform(get("/me/home").session(session)).andExpect(status().isOk()).andReturn()).get("data");
        assertTrue(home.at("/clockInCommand").isMissingNode() && home.at("/clockOutCommand").isMissingNode());
        assertEquals(today.atTime(9, 17).atZone(ZoneId.of("Asia/Seoul")).toInstant().toString(), home.at("/workspaceHome/today/inRecordedAt").asString());
        assertTrue(data.at("/day/confirmation").isNull());
        assertEquals(2, data.at("/day/events").size());
        assertEquals(2, data.at("/day/effectiveEvents").size());
        var day = (DaySnapshot) result.getModelAndView().getModel().get("day");
        for (var event : day.events()) {
            String expected = today + (event.kind().equals("IN") ? " 09:17:00" : " 18:41:00");
            assertEquals(expected, data.at("/eventTimes/" + event.id()).asString());
        }
        assertEquals(day.events(), day.effectiveEvents());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM tna.attendance_event WHERE tenant_id=? AND employee_id=?",
                Integer.class, tenantId, employeeId));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM tna.work_confirmation WHERE tenant_id=? AND employee_id=?",
                Integer.class, tenantId, employeeId));
    }

    @Test
    void personalCalendarShowsSelectedDateAndCrossesTheYearInNavigation() throws Exception {
        mvc.perform(get("/me/schedule").session(login())
                        .param("month", "2026-12").param("date", "2026-12-31"))
                .andExpect(status().isOk()).andExpect(view().name("workspace/schedule"))
                .andExpect(model().attributeExists("workspaceCalendar", "selectedDay"))
                .andExpect(ReactPageAssertions.page())
                .andExpect(content().string(containsString("2026-12-31")))
                .andExpect(content().string(containsString("2027-01")))
                .andExpect(result -> assertEquals(2, ReactPageAssertions.envelope(result)
                        .at("/data/workspaceCalendar/leadingBlanks").size()))
                .andExpect(ReactPageAssertions.page());
        mvc.perform(get("/me/schedule").session(login()).param("month", "2026-11"))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(0, ReactPageAssertions.envelope(result)
                        .at("/data/workspaceCalendar/leadingBlanks").size()));
    }

    @Test
    void forgedTenantAndEmployeeParametersCannotChangeTheCalendarSubject() throws Exception {
        var result = mvc.perform(get("/me/schedule").session(login())
                        .param("month", "2026-10").param("date", "2026-10-26")
                        .param("tenantId", DatabaseFixture.TENANT_B.toString())
                        .param("employeeId", DatabaseFixture.EMPLOYEE_B.toString()))
                .andExpect(status().isOk()).andReturn();
        var selected = (DaySnapshot) result.getModelAndView().getModel().get("selectedDay");
        assertEquals(employeeId, selected.employeeId());
        assertEquals(LocalDate.of(2026, 10, 26), selected.workDate());
    }

    @Test
    void selectedDateMustBelongToTheRequestedMonth() throws Exception {
        var session = login();
        mvc.perform(get("/me/schedule").session(session)
                        .param("month", "2026-02").param("date", "2026-03-01"))
                .andExpect(status().is(422));
        mvc.perform(get("/me/schedule").session(session).param("month", "not-a-month"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void calendarRequiresAnAuthenticatedCustomerSession() throws Exception {
        mvc.perform(get("/me/schedule")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    private MockHttpSession login() throws Exception {
        return (MockHttpSession) mvc.perform(post("/login").with(csrf())
                        .with(request -> { request.setRemoteAddr(remoteAddress); return request; })
                        .param("companyCode", companyCode)
                        .param("email", "workspace@example.test").param("password", PASSWORD))
                .andExpect(redirectedUrl("/me/home"))
                .andReturn().getRequest().getSession(false);
    }
}
