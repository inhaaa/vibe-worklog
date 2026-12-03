package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgChartApplyBatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "tna.daily-batch.enabled=true")
@AutoConfigureMockMvc
class OrgChartWebIT {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PAGE = "application/vnd.worklog.page+json";
    @Autowired MockMvc mvc;
    @Autowired OrgChartApplyBatch batch;
    private JdbcTemplate database;
    private UUID tenant;
    private TnaPrincipal manager;
    private LocalDate today;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        var fixture = DatabaseFixture.start();
        properties.add("spring.datasource.url", fixture::jdbcUrl);
        properties.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        properties.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        properties.add("spring.datasource.hikari.maximum-pool-size", () -> 5);
        properties.add("tna.auth.url", fixture::jdbcUrl);
        properties.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        properties.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    @BeforeEach
    void syntheticCompany() {
        database = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        tenant = UUID.randomUUID();
        database.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 조직도 회사')",
                tenant, "CHART-" + tenant);
        manager = member("ADMIN", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
    }

    @Test
    void directOrganizationChangesKeepTheCurrentChartAndAFutureChartAppliesOnItsStartDate() throws Exception {
        UUID root = organization("ROOT", null), team = organization("TEAM", root);
        // 기존 경로로 이름을 바꾸면 적용중 조직도(없으면 '최초 조직도')가 조직 행과 같아진다.
        mvc.perform(bulk(List.of(row(team, "TEAM", "인사팀", root, "UPDATE", 0L)))).andExpect(status().isSeeOther());
        var current = page(null);
        assertEquals("최초 조직도", current.at("/data/organizationChart/versions/0/name").asString());
        assertEquals("CURRENT", current.at("/data/organizationChart/versions/0/status").asString());
        assertTrue(current.at("/data/organizationChart/sheet/rows").toString().contains("인사팀"));

        // 미래 조직도: 직전 버전을 복사하고 편집은 조직 행을 바꾸지 않는다.
        var created = mvc.perform(create(today.plusDays(10), "")).andExpect(status().isSeeOther()).andReturn();
        UUID future = UUID.fromString(created.getResponse().getRedirectedUrl().replaceAll(".*versionId=", ""));
        var futurePage = page(future);
        assertEquals("FUTURE", futurePage.at("/data/organizationChart/selected/status").asString());
        assertEquals(today.plusDays(10) + " 조직도", futurePage.at("/data/organizationChart/selected/name").asString());
        assertEquals(2, futurePage.at("/data/organizationChart/sheet/rows").size());
        var renamed = row(team, "TEAM", "피플팀", root, "UPDATE", 0L);
        var added = row(null, "", "채용파트", team, "CREATE", null);
        mvc.perform(save(future, 0, List.of(renamed, added))).andExpect(status().isSeeOther());
        assertEquals("인사팀", name(team));
        UUID part = database.queryForObject("SELECT id FROM tna.organization WHERE tenant_id=? AND name='채용파트'", UUID.class, tenant);
        assertFalse(active(part));

        // 시작일이 된 것처럼 바꾸고 배치를 돌리면 적용된다.
        database.update("DELETE FROM tna.org_chart_version WHERE tenant_id=? AND id<>?", tenant, future);
        database.update("UPDATE tna.org_chart_version SET valid_from=? WHERE tenant_id=? AND id=?", today, tenant, future);
        assertEquals(1, batch.run(List.of(tenant)));
        assertEquals("피플팀", name(team));
        assertTrue(active(part));
        assertEquals(team, parent(part));
        assertEquals("CURRENT", page(future).at("/data/organizationChart/selected/status").asString());
        assertEquals(0, batch.run(List.of(tenant)));
    }

    @Test
    void savingTheCurrentChartAppliesAtOnceAndRefusesToDropOrganizationsWithMembers() throws Exception {
        UUID root = organization("ROOT", null), team = organization("TEAM", root);
        UUID current = createToday();
        mvc.perform(save(current, 0, List.of(row(team, "TEAM", "바뀐 팀", root, "UPDATE", 0L)))).andExpect(status().isSeeOther());
        assertEquals("바뀐 팀", name(team));
        assign(team);
        var drop = row(team, "TEAM", "바뀐 팀", root, "DEACTIVATE", 1L);
        drop.put("active", false);
        mvc.perform(save(current, 1, List.of(drop))).andExpect(status().is(422))
                .andExpect(view().name("org/organization-chart"))
                .andExpect(ReactPageAssertions.dataPresent("/error"));
        assertTrue(active(team));
        var orphan = row(root, "ROOT", "원본 ROOT", null, "DEACTIVATE", 1L);
        orphan.put("active", false);
        mvc.perform(save(current, 1, List.of(orphan))).andExpect(status().is(422))
                .andExpect(ReactPageAssertions.data("/organizationChart/sheet/errors/0/field", "parentId"));
        mvc.perform(save(current, 0, List.of(row(team, "TEAM", "옛 버전", root, "UPDATE", 0L)))).andExpect(status().isConflict());
    }

    @Test
    void directOrganizationUpdateRejectsAnEarlierChartSheet() throws Exception {
        UUID root = organization("ROOT", null), team = organization("TEAM", root);
        UUID current = createToday();
        long openedVersion = page(current).at("/data/organizationChart/selected/version").asLong();
        var staleRow = row(team, "TEAM", "원본 TEAM", root, "UPDATE", openedVersion);
        staleRow.put("sortOrder", 2);

        mvc.perform(authenticated(post("/admin/organizations/{id}/changes", team), manager).with(csrf()).accept(PAGE)
                        .param("code", "TEAM").param("name", "최신 팀").param("parentId", root.toString())
                        .param("active", "true").param("expectedVersion", "0").param("reason", "합성 단건 변경")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther());
        mvc.perform(save(current, openedVersion, List.of(staleRow))).andExpect(status().isConflict());
        assertEquals("최신 팀", name(team));
        assertEquals(openedVersion + 1, page(current).at("/data/organizationChart/selected/version").asLong());
    }

    @Test
    void pastChartsAreReadOnlyAndOnlyFutureChartsCanBeDeleted() throws Exception {
        UUID root = organization("ROOT", null);
        UUID past = UUID.randomUUID(), current = UUID.randomUUID();
        version(past, today.minusDays(30), true);
        version(current, today.minusDays(1), true);
        for (UUID id : List.of(past, current)) node(id, root, "원본 ROOT");
        var chart = page(past);
        assertEquals("PAST", chart.at("/data/organizationChart/selected/status").asString());
        assertFalse(chart.at("/data/organizationChart/editable").asBoolean());
        assertEquals(today.minusDays(2).toString(), chart.at("/data/organizationChart/selected/lastDay").asString());
        mvc.perform(save(past, 0, List.of(row(root, "ROOT", "과거 수정", null, "UPDATE", 0L)))).andExpect(status().is(422));
        mvc.perform(delete(current, 0)).andExpect(status().is(422));
        mvc.perform(create(today.minusDays(3), "과거")).andExpect(status().is(422));
        var future = mvc.perform(create(today.plusDays(5), "개편안")).andExpect(status().isSeeOther()).andReturn();
        UUID id = UUID.fromString(future.getResponse().getRedirectedUrl().replaceAll(".*versionId=", ""));
        mvc.perform(create(today.plusDays(5), "같은 날")).andExpect(status().is(422));
        mvc.perform(delete(id, 0)).andExpect(status().isSeeOther());
        assertEquals(0, database.queryForObject("SELECT count(*) FROM tna.org_chart_version WHERE tenant_id=? AND id=?", Integer.class, tenant, id));
    }

    @Test
    void aFailedNightlyApplyIsRecordedOnTheVersionAndOtherCompaniesStayHidden() throws Exception {
        UUID root = organization("ROOT", null), team = organization("TEAM", root);
        assign(team);
        UUID due = UUID.randomUUID();
        version(due, today, false);
        node(due, root, "원본 ROOT");
        assertEquals(0, batch.run(List.of(tenant)));
        assertTrue(active(team));
        String error = database.queryForObject("SELECT apply_error FROM tna.org_chart_version WHERE tenant_id=? AND id=?", String.class, tenant, due);
        assertTrue(error.contains("원본 TEAM"));
        assertEquals("PENDING", page(due).at("/data/organizationChart/selected/status").asString());
        UUID other = UUID.randomUUID();
        TnaPrincipal outsider = otherCompanyAdmin(other);
        mvc.perform(authenticated(get("/admin/organization-chart"), outsider).accept(PAGE).param("versionId", due.toString()))
                .andExpect(status().isOk()).andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains(due.toString())));
        mvc.perform(authenticated(post("/admin/organization-chart/" + due + "/delete"), outsider).with(csrf())
                .param("commandId", UUID.randomUUID().toString()).param("expectedVersion", "0").param("reason", "타사"))
                .andExpect(status().isNotFound());
        mvc.perform(authenticated(get("/admin/organization-chart"), member("E1", Set.of("EMPLOYEE")))).andExpect(status().isForbidden());
    }

    private UUID createToday() throws Exception {
        var result = mvc.perform(create(today, "오늘 조직도")).andExpect(status().isSeeOther()).andReturn();
        return UUID.fromString(result.getResponse().getRedirectedUrl().replaceAll(".*versionId=", ""));
    }

    private tools.jackson.databind.JsonNode page(UUID versionId) throws Exception {
        var request = authenticated(get("/admin/organization-chart"), manager).accept(PAGE);
        if (versionId != null) request.param("versionId", versionId.toString());
        MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        return ReactPageAssertions.envelope(result);
    }

    private MockHttpServletRequestBuilder create(LocalDate from, String name) {
        return authenticated(post("/admin/organization-chart"), manager).with(csrf()).accept(PAGE)
                .param("commandId", UUID.randomUUID().toString()).param("validFrom", from.toString())
                .param("name", name).param("reason", "합성 조직 개편");
    }

    private MockHttpServletRequestBuilder delete(UUID id, long version) {
        return authenticated(post("/admin/organization-chart/" + id + "/delete"), manager).with(csrf()).accept(PAGE)
                .param("commandId", UUID.randomUUID().toString()).param("expectedVersion", Long.toString(version)).param("reason", "합성 삭제");
    }

    private MockHttpServletRequestBuilder save(UUID versionId, long version, List<Map<String, Object>> rows) {
        return authenticated(post("/admin/organization-chart/" + versionId + "/bulk"), manager).with(csrf()).accept(PAGE)
                .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 조직도 편집")
                .param("expectedVersion", Long.toString(version)).param("rows", JSON.writeValueAsString(rows));
    }

    private MockHttpServletRequestBuilder bulk(List<Map<String, Object>> rows) {
        return authenticated(post("/admin/organizations/bulk"), manager).with(csrf()).accept(PAGE)
                .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 시트 저장")
                .param("rows", JSON.writeValueAsString(rows));
    }

    private Map<String, Object> row(UUID id, String code, String name, UUID parent, String operation, Long version) {
        var row = new LinkedHashMap<String, Object>();
        row.put("clientRowId", UUID.randomUUID().toString()); row.put("id", id); row.put("expectedVersion", version);
        row.put("operation", operation); row.put("code", code); row.put("name", name); row.put("parentId", parent); row.put("active", true);
        return row;
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, TnaPrincipal actor) {
        return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList())));
    }

    private UUID organization(String code, UUID parent) {
        UUID id = UUID.randomUUID();
        database.update("INSERT INTO tna.organization(tenant_id,id,code,name,parent_id,created_by,updated_by) VALUES (?,?,?,?,?,?,?)",
                tenant, id, code, "원본 " + code, parent, manager.accountId(), manager.accountId());
        return id;
    }

    private void version(UUID id, LocalDate from, boolean applied) {
        database.update("INSERT INTO tna.org_chart_version(tenant_id,id,name,valid_from,applied_at,created_by,updated_by) VALUES (?,?,?,?,?,?,?)",
                tenant, id, from + " 조직도", from, applied ? java.sql.Timestamp.from(Instant.now()) : null, manager.accountId(), manager.accountId());
    }

    private void node(UUID version, UUID organization, String name) {
        database.update("INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,name) VALUES (?,?,?,?)", tenant, version, organization, name);
    }

    private void assign(UUID organization) {
        UUID employee = UUID.randomUUID();
        database.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,'합성 소속 사원',?)",
                tenant, employee, "M-" + employee.toString().substring(0, 8), today.minusYears(1));
        database.update("INSERT INTO tna.employee_assignment(tenant_id,id,employee_id,organization_id,valid_from,reason,created_by,updated_by) VALUES (?,?,?,?,?,'합성',?,?)",
                tenant, UUID.randomUUID(), employee, organization, today.minusMonths(1), manager.accountId(), manager.accountId());
    }

    private String name(UUID id) { return database.queryForObject("SELECT name FROM tna.organization WHERE tenant_id=? AND id=?", String.class, tenant, id); }
    private boolean active(UUID id) { return database.queryForObject("SELECT active FROM tna.organization WHERE tenant_id=? AND id=?", Boolean.class, tenant, id); }
    private UUID parent(UUID id) { return database.queryForObject("SELECT parent_id FROM tna.organization WHERE tenant_id=? AND id=?", UUID.class, tenant, id); }

    private TnaPrincipal otherCompanyAdmin(UUID other) {
        database.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'다른 회사')", other, "OTHER-" + other);
        UUID employee = UUID.randomUUID(), account = UUID.randomUUID();
        database.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,'X1','다른 회사 사원',?)", other, employee, today.minusYears(1));
        database.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)", other, account, employee, account + "@example.test", "synthetic");
        for (String role : List.of("EMPLOYEE", "ATTENDANCE_ADMIN")) database.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", other, account, role);
        return new TnaPrincipal(other, account, employee, 1, Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), Instant.now());
    }

    private TnaPrincipal member(String number, Set<String> roles) {
        UUID id = UUID.randomUUID(), account = UUID.randomUUID();
        database.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,'합성 조직도 사원',?)",
                tenant, id, number, today.minusYears(1));
        database.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, account, id, account + "@example.test", "synthetic-chart-password-hash");
        for (String role : roles) database.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, account, role);
        return new TnaPrincipal(tenant, account, id, 1, roles, Instant.now());
    }
}
