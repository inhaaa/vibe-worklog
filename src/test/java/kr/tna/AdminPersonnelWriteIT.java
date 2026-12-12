package kr.tna;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AdminPersonnelWriteIT {
    private static final String PAGE_JSON = "application/vnd.worklog.page+json";
    private static final String BASE_NAME = "합성 인사 사원";
    private static final String SAVED_NAME = "합성 인사 변경";
    private static final String ORIGINAL_ENGLISH = "Synthetic Original";
    private static final String SAVED_ENGLISH = "Synthetic Updated";

    @Autowired MockMvc mvc;
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
    private JdbcTemplate db;
    private UUID tenant;
    private TnaPrincipal admin;
    private TnaPrincipal employee;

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
    void company() {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        tenant = companyId();
        admin = member(tenant, "ADMIN", "합성 담당자", true);
        employee = member(tenant, "P001", BASE_NAME, false);
    }

    @Test
    void basicCategoryRevalidatesCommonCodesAndActiveJobsAndKeepsUnchangedLegacyValues() throws Exception {
        seedDetails();
        UUID grade = categoryCodeGroup(tenant, admin.accountId(), "GRADE", "합성 직급", true);
        UUID fallback = categoryCodeGroup(tenant, admin.accountId(), "OLD_GRADE", "직급", true);
        UUID position = categoryCodeGroup(tenant, admin.accountId(), "OLD_POSITION", "직책", true);
        UUID job = categoryCodeGroup(tenant, admin.accountId(), "JOB", "직무", true);
        categoryCode(tenant, admin.accountId(), grade, "G1", "합성 선임", true);
        categoryCode(tenant, admin.accountId(), grade, "G2", "합성 선임", true);
        categoryCode(tenant, admin.accountId(), grade, "G3", "비활성 직급", false);
        categoryCode(tenant, admin.accountId(), fallback, "OLD", "대체 직급", true);
        categoryCode(tenant, admin.accountId(), position, "P1", "합성 팀장", true);
        categoryCode(tenant, admin.accountId(), job, "J1", "이전 공통코드 직무", true);
        var foreignAdmin = member(companyId(), "OTHER", "타사 담당자", true);
        UUID foreign = categoryCodeGroup(foreignAdmin.tenantId(), foreignAdmin.accountId(), "GRADE", "직급", true);
        categoryCode(foreignAdmin.tenantId(), foreignAdmin.accountId(), foreign, "F1", "타사 직급", true);
        db.update("""
                INSERT INTO tna.job(tenant_id,id,code,name,active,created_by,updated_by)
                VALUES (?,gen_random_uuid(),'WORK','업무기획',true,?,?), (?,gen_random_uuid(),'OFF','비활성 직무',false,?,?),
                       (?,gen_random_uuid(),'FOREIGN','타사 직무',true,?,?)
                """, tenant, admin.accountId(), admin.accountId(), tenant, admin.accountId(), admin.accountId(),
                foreignAdmin.tenantId(), foreignAdmin.accountId(), foreignAdmin.accountId());
        db.update("""
                INSERT INTO tna.employee_personnel(tenant_id,employee_id,grade_name,job_name,version,updated_by)
                VALUES (?,?,'기존 직급','기존 직무',1,?)
                """, tenant, employee.employeeId(), admin.accountId());

        mvc.perform(get("/admin/employees/bulk-edit").with(as(admin)).accept(PAGE_JSON)
                        .param("q", "P001").param("category", "basic"))
                .andExpect(ReactPageAssertions.data("/personnelCodeOptions/gradeName",
                        List.of(Map.of("code", "G1", "name", "합성 선임"))))
                .andExpect(ReactPageAssertions.data("/personnelCodeOptions/positionName/0/name", "합성 팀장"))
                .andExpect(ReactPageAssertions.data("/personnelCodeOptions/jobName", List.of(Map.of("code", "WORK", "name", "업무기획"))))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/jobName", "기존 직무"))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/gradeName", "기존 직급"));
        for (String rejected : List.of("비활성 직급", "대체 직급", "타사 직급", "합성 팀장")) {
            mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(
                            categoryBasicEdit("invalid-code", employee.employeeId(), 1, 0, 1, Map.of("gradeName", rejected)))))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.errors[0].clientRowId").value("invalid-code"));
        }
        for (String rejected : List.of("이전 공통코드 직무", "비활성 직무", "타사 직무")) {
            mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(
                            categoryBasicEdit("invalid-job", employee.employeeId(), 1, 0, 1, Map.of("jobName", rejected)))))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.errors[0].clientRowId").value("invalid-job"));
        }
        mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(
                        categoryBasicEdit("legacy-code", employee.employeeId(), 1, 0, 1,
                                Map.of("gradeName", "기존 직급", "jobName", "기존 직무")))))
                .andExpect(status().isOk());
        mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(
                        categoryBasicEdit("new-code", employee.employeeId(), 1, 0, 1,
                                Map.of("gradeName", "합성 선임", "jobName", "업무기획")))))
                .andExpect(status().isOk());
        assertEquals("합성 선임", db.queryForObject("""
                SELECT grade_name FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?
                """, String.class, tenant, employee.employeeId()));
        assertEquals("업무기획", db.queryForObject("""
                SELECT job_name FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?
                """, String.class, tenant, employee.employeeId()));
    }

    private UUID categoryCodeGroup(UUID company, UUID actor, String code, String name, boolean active) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.common_code_group(tenant_id,id,code,name,active,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?)
                """, company, id, code, name, active, actor, actor);
        return id;
    }

    private void categoryCode(UUID company, UUID actor, UUID group, String code, String name, boolean active) {
        db.update("""
                INSERT INTO tna.common_code(tenant_id,id,group_id,code,name,active,created_by,updated_by)
                VALUES (?,gen_random_uuid(),?,?,?,?,?,?)
                """, company, group, code, name, active, actor, actor);
    }

    @Test
    void basicCategoryExposesThreeExpectedVersionsAndPreservesBasicDataAndPhotoAcrossTwoEmployees() throws Exception {
        seedDetails();
        TnaPrincipal other = member(tenant, "P002", "합성 두 번째 사원", false);
        byte[] photo = EmployeePhotoTest.image("png");
        db.update("""
                INSERT INTO tna.employee_personnel(tenant_id,employee_id,grade_name,photo_content_type,
                    photo_bytes,version,updated_by)
                VALUES (?,?,'합성 선임','image/png',?,1,?)
                """, tenant, employee.employeeId(), photo, admin.accountId());
        mvc.perform(get("/admin/employees/bulk-edit").with(as(admin)).accept(PAGE_JSON)
                        .param("q", "P001").param("category", "basic"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/personnelCategoryVersions/" + employee.employeeId(), 1))
                .andExpect(ReactPageAssertions.data("/personnelBasicVersions/" + employee.employeeId() + "/employeeVersion", 0))
                .andExpect(ReactPageAssertions.data("/personnelBasicVersions/" + employee.employeeId() + "/personnelVersion", 1))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/displayName", BASE_NAME))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/englishName", ORIGINAL_ENGLISH))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/gradeName", "합성 선임"))
                .andExpect(jsonPath("$.data.personnelCategoryRows[0].fields.photoData").doesNotExist());

        var changes = List.of(
                categoryBasicEdit("first-basic", employee.employeeId(), 1, 0, 1, Map.of("displayName", SAVED_NAME)),
                categoryBasicEdit("second-basic", other.employeeId(), 0, 0, 0, Map.of("englishName", SAVED_ENGLISH)));
        mvc.perform(categoryBatch(UUID.randomUUID(), "basic", changes))
                .andExpect(status().isOk()).andExpect(content().json("{}"));
        assertEquals(SAVED_NAME, db.queryForObject("SELECT display_name FROM tna.employee WHERE tenant_id=? AND id=?",
                String.class, tenant, employee.employeeId()));
        assertEquals(ORIGINAL_ENGLISH, detail("english_name"));
        assertArrayEquals(photo, db.queryForObject("""
                SELECT photo_bytes FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?
                """, byte[].class, tenant, employee.employeeId()));
        assertEquals(SAVED_ENGLISH, db.queryForObject("""
                SELECT english_name FROM tna.employee_personal_details WHERE tenant_id=? AND employee_id=?
                """, String.class, tenant, other.employeeId()));
    }

    @Test
    void basicCategoryChecksRequiredAndStaleEmployeeAndPersonnelVersionsBeforeCompletingTheBatch() throws Exception {
        seedDetails();
        TnaPrincipal other = member(tenant, "P002", "합성 충돌 사원", false);
        var first = categoryBasicEdit("first-basic", employee.employeeId(), 1, 0, 0, Map.of("displayName", SAVED_NAME));
        for (var stale : List.of(
                categoryBasicEdit("stale-basic", other.employeeId(), 0, 1, 0, Map.of("englishName", SAVED_ENGLISH)),
                categoryBasicEdit("stale-basic", other.employeeId(), 0, 0, 1, Map.of("englishName", SAVED_ENGLISH)))) {
            mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(first, stale)))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0].clientRowId").value("stale-basic"));
        }
        var missing = categoryEdit("missing-basic", other.employeeId(), 0, Map.of("englishName", SAVED_ENGLISH));
        mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(missing)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.errors[0].clientRowId").value("missing-basic"));
        var photo = categoryBasicEdit("photo-basic", other.employeeId(), 0, 0, 0, Map.of("photoAction", "CLEAR"));
        mvc.perform(categoryBatch(UUID.randomUUID(), "basic", List.of(photo)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.errors[0].clientRowId").value("photo-basic"));
        assertEquals(0L, employeeVersion());
        assertEquals(0L, db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=?", Long.class, tenant));
    }

    private Map<String, Object> categoryBasicEdit(String row, UUID employeeId, int detailsVersion,
            int employeeVersion, int personnelVersion, Map<String, String> fields) {
        var change = new java.util.HashMap<>(categoryEdit(row, employeeId, detailsVersion, fields));
        change.put("employeeVersion", employeeVersion);
        change.put("personnelVersion", personnelVersion);
        return change;
    }

    @Test
    void categoryGridProvidesEditableFieldsWithoutDetailedAddressAndSavesTwoEmployeesAtomically() throws Exception {
        seedDetails();
        TnaPrincipal other = member(tenant, "P002", "합성 두 번째 사원", false);
        mvc.perform(get("/admin/employees/bulk-edit").with(as(admin)).accept(PAGE_JSON).param("category", "contact"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/personnelCategoryVersions/" + employee.employeeId(), 1))
                .andExpect(ReactPageAssertions.data("/personnelCategoryVersions/" + other.employeeId(), 0))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/postalCode", "01234"))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/address", "기존 합성 주소"))
                .andExpect(jsonPath("$.data.personnelCategoryRows[0].fields.addressDetail").doesNotExist())
                .andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains("합성 상세")));
        var changes = List.of(
                categoryEdit("first", employee.employeeId(), 1, Map.of("address", "")),
                categoryEdit("second", other.employeeId(), 0, Map.of("mobilePhone", "010-0000-9999")));
        UUID command = UUID.randomUUID();
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(categoryBatch(command, "contact", changes)).andExpect(status().isOk()).andExpect(content().json("{}"));
        }
        assertNull(detail("address"));
        assertEquals("010-0000-1234", detail("mobile_phone"));
        assertEquals("010-0000-9999", db.queryForObject("""
                SELECT mobile_phone FROM tna.employee_personal_details WHERE tenant_id=? AND employee_id=?
                """, String.class, tenant, other.employeeId()));
        assertEquals(1L, audits(command));
        assertEquals(2L, db.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND action='EMPLOYEE_PERSONNEL_CONTACT_UPDATE'
                """, Long.class, tenant));
    }

    @Test
    void categoryBatchMapsStaleVersionToTheCorrectRowAndRollsBackTheEarlierEmployee() throws Exception {
        seedDetails();
        TnaPrincipal other = member(tenant, "P002", "합성 충돌 사원", false);
        UUID command = UUID.randomUUID();
        var changes = List.of(
                categoryEdit("previous", employee.employeeId(), 1, Map.of("address", "변경되지 않아야 하는 주소")),
                categoryEdit("stale", other.employeeId(), 1, Map.of("mobilePhone", "010-0000-9999")));
        mvc.perform(categoryBatch(command, "contact", changes)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors[0].clientRowId").value("stale"));
        assertEquals("기존 합성 주소", detail("address"));
        assertEquals(1L, version("employee_personal_details"));
        assertEquals(0L, audits(command));
        assertEquals(0L, db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=?", Long.class, tenant));
    }

    @Test
    void categoryBatchRejectsForeignEmployeesAndNonEditableCategories() throws Exception {
        var foreign = member(companyId(), "OUT", "다른 회사 사원", false);
        var changes = List.of(categoryEdit("foreign", foreign.employeeId(), 0, Map.of("address", "외부 자료")));
        mvc.perform(categoryBatch(UUID.randomUUID(), "contact", changes)).andExpect(status().isNotFound());
        mvc.perform(categoryBatch(UUID.randomUUID(), "appointments", changes)).andExpect(status().isForbidden());
    }

    private Map<String, Object> categoryEdit(String row, UUID employeeId, int version, Map<String, String> fields) {
        return Map.of("clientRowId", row, "employeeId", employeeId, "detailsVersion", version,
                "operation", "UPSERT", "fields", fields);
    }

    private MockHttpServletRequestBuilder categoryBatch(UUID command, String category, List<?> changes) {
        String json = JsonMapper.builder().build().writeValueAsString(Map.of(
                "commandId", command, "category", category, "changeReason", "합성 구분별 사유", "changes", changes));
        return post("/admin/employees/bulk-edit/personnel").with(as(admin)).with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(json);
    }

    @Test
    void batchPreservesOmittedFieldsAllowsClearingAndReplaysWithoutDuplicateHistory() throws Exception {
        seedDetails();
        UUID command = UUID.randomUUID();
        var changes = List.of(
                Map.of("tab", "basic", "operation", "UPSERT", "fields", Map.of("englishName", "")),
                Map.of("tab", "education", "operation", "UPSERT", "fields",
                        Map.of("title", "합성 학교", "effectiveFrom", "", "major", "")),
                Map.of("tab", "family", "operation", "UPSERT", "fields", Map.of("relationship", "PARENT", "familyName", "")),
                Map.of("tab", "contact", "operation", "UPSERT", "fields", Map.of("address", "")));
        for (int replay = 0; replay < 2; replay++) {
            mvc.perform(batch(command, changes, "합성 일괄 사유"))
                    .andExpect(status().isOk())
                    .andExpect(ReactPageAssertions.data("/employeeHeader/employeeName", BASE_NAME));
        }
        assertEquals(0, employeeVersion());
        assertNull(detail("english_name"));
        assertNull(detail("address"));
        assertEquals("010-0000-1234", detail("mobile_phone"));
        assertEquals(2L, rows("employee_personal_entry"));
        assertNull(db.queryForObject("""
                SELECT effective_from FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND kind='EDUCATION'
                """, LocalDate.class, tenant, employee.employeeId()));
        assertEquals(1L, audits(command));
        assertEquals(4L, db.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND target_id=?
                  AND action<>'EMPLOYEE_PERSONNEL_BATCH_UPDATE' AND reason='합성 일괄 사유'
                """, Long.class, tenant, employee.employeeId()));
        var history = get("/admin/employees/personnel-history").param("q", "P001").accept(PAGE_JSON);
        mvc.perform(history.with(as(admin)))
                .andExpect(status().isOk()).andExpect(view().name("admin-personnel-history"))
                .andExpect(ReactPageAssertions.page())
                .andExpect(result -> {
                    var rows = ReactPageAssertions.envelope(result).at("/data/rows");
                    assertEquals(4, rows.size());
                    var changesByTab = new java.util.HashMap<String, String>();
                    rows.forEach(row -> {
                        assertEquals("P001", row.get("employeeNumber").asString());
                        assertEquals("합성 담당자", row.get("actorName").asString());
                        assertEquals("합성 일괄 사유", row.get("changeReason").asString());
                        changesByTab.put(row.get("tab").asString(), row.get("action").asString());
                    });
                    assertEquals(Map.of("basic", "UPDATE", "family", "CREATE", "education", "CREATE",
                            "contact", "UPDATE"), changesByTab);
                });
        mvc.perform(get("/admin/employees/personnel-history").with(as(employee)).accept(PAGE_JSON))
                .andExpect(status().isForbidden());
        TnaPrincipal outsider = member(companyId(), "OUT", "다른 회사 담당자", true);
        mvc.perform(get("/admin/employees/personnel-history").with(as(outsider)).param("q", "P001").accept(PAGE_JSON))
                .andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/rows", List.of()));
    }

    @Test
    void singletonTabsCannotBeDeletedAsRows() throws Exception {
        seedDetails();
        LocalDate left = today.minusDays(3);
        db.update("UPDATE tna.employee SET left_on=? WHERE tenant_id=? AND id=?", left, tenant, employee.employeeId());
        for (String tab : List.of("basic", "contact")) {
            UUID commandId = UUID.randomUUID();
            mvc.perform(batch(commandId, List.of(Map.of("tab", tab, "operation", "DELETE")), ""))
                    .andExpect(status().isUnprocessableEntity());
            assertEquals(0L, audits(commandId));
        }
        assertEquals(left, db.queryForObject("SELECT left_on FROM tna.employee WHERE tenant_id=? AND id=?",
                LocalDate.class, tenant, employee.employeeId()));
        assertEquals("기존 합성 주소", detail("address"));
    }

    @Test
    void invalidLaterRowRollsBackEarlierChangesAndAudits() throws Exception {
        seedDetails();
        UUID command = UUID.randomUUID();
        mvc.perform(batch(command, List.of(
                        Map.of("tab", "contact", "operation", "UPSERT", "fields", Map.of("address", "바뀌면 안 되는 주소")),
                        Map.of("tab", "education", "operation", "UPSERT", "fields", Map.of("title", ""))), ""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(view().name("org/personnel"));
        assertEquals("기존 합성 주소", detail("address"));
        assertEquals(1L, version("employee_personal_details"));
        assertEquals(0L, audits(command));
        assertEquals(0L, db.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND target_id=?
                """, Long.class, tenant, employee.employeeId()));
    }

    private MockHttpServletRequestBuilder batch(UUID command, List<?> changes, String reason) {
        String json = JsonMapper.builder().build().writeValueAsString(Map.of(
                "commandId", command, "employeeVersion", 0, "personnelVersion", 0, "detailsVersion", 1,
                "changeReason", reason, "changes", changes));
        return post(personnelPath() + "/tabs/batch").with(as(admin)).with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON).accept(PAGE_JSON).content(json);
    }

    @Test
    void basicUpdatesThreeSourcesAndHeaderWithOneReplayableCommand() throws Exception {
        seedDetails();
        UUID command = UUID.randomUUID();
        byte[] image = EmployeePhotoTest.image("png");
        String photo = Base64.getEncoder().encodeToString(image);
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(basic(command, 1, "24", "REPLACE", photo))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(returnTo("basic")));
        }

        mvc.perform(get(personnelPath()).with(as(admin)).param("tab", "basic").accept(PAGE_JSON))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "basic"))
                .andExpect(ReactPageAssertions.data("/employeeHeader/employeeNo", "P001"))
                .andExpect(ReactPageAssertions.data("/employeeHeader/employeeName", SAVED_NAME))
                .andExpect(ReactPageAssertions.data("/employeeHeader/gradeName", "합성 선임"))
                .andExpect(ReactPageAssertions.data("/employeeHeader/employmentStatus", "ON_LEAVE"));
        assertEquals(1L, employeeVersion());
        assertEquals(1L, version("employee_personnel"));
        assertEquals(2L, version("employee_personal_details"));
        assertEquals(1L, rows("employee_employment_status"));
        assertEquals(2L, db.queryForObject("SELECT auth_version FROM tna.tenant_account WHERE tenant_id=? AND id=?",
                Long.class, tenant, employee.accountId()));
        assertArrayEquals(image, db.queryForObject("SELECT photo_bytes FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?",
                byte[].class, tenant, employee.employeeId()));
        assertEquals(SAVED_ENGLISH, detail("english_name"));
        assertEquals("기존 합성 주소", detail("address"));
        assertEquals("010-0000-1234", detail("mobile_phone"));
        assertEquals(1L, audits(command));
        String audit = db.queryForObject("""
                SELECT concat(before_state::text, after_state::text) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                """, String.class, tenant, command);
        assertNotNull(audit);
        assertFalse(audit.contains(photo));
        assertFalse(audit.contains(SAVED_ENGLISH));
        assertFalse(audit.contains(today.minusYears(28).toString()));
        var history = mvc.perform(get("/admin/employees/personnel-history").param("q", "P001").with(as(admin)).accept(PAGE_JSON))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode fields = ReactPageAssertions.envelope(history).at("/data/rows/0/fields");
        assertTrue(fields.isArray());
        Map<String, JsonNode> changes = new HashMap<>();
        fields.forEach(field -> assertNull(changes.put(field.path("field").asString(), field)));
        assertTrue(changes.containsKey("직급"));
        assertTrue(changes.containsKey("영문성명"));
        assertEquals("합성 선임", changes.get("직급").path("after").asString());
        assertEquals("등록", changes.get("영문성명").path("before").asString());
        assertEquals("변경", changes.get("영문성명").path("after").asString());
    }

    @Test
    void staleOrInvalidBasicRequestPreservesAllSourcesAndKeepsTheSubmittedTab() throws Exception {
        seedDetails();
        String before = snapshot();
        UUID stale = UUID.randomUUID();
        mvc.perform(basic(stale, 0, "24", "KEEP", ""))
                .andExpect(status().isConflict()).andExpect(view().name("org/personnel"))
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "basic"))
                .andExpect(ReactPageAssertions.data("/tabConflict", true))
                .andExpect(ReactPageAssertions.data("/tabDraft/commandId", stale.toString()))
                .andExpect(ReactPageAssertions.data("/tabDraft/displayName", SAVED_NAME))
                .andExpect(result -> {
                    String body = ReactPageAssertions.envelope(result).toString();
                    assertTrue(body.contains(SAVED_NAME));
                    assertTrue(body.contains(ORIGINAL_ENGLISH));
                });
        assertEquals(before, snapshot());
        assertEquals(0L, audits(stale));

        UUID invalid = UUID.randomUUID();
        mvc.perform(basic(invalid, 1, "1201", "KEEP", ""))
                .andExpect(status().isUnprocessableEntity()).andExpect(view().name("org/personnel"))
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "basic"));
        assertEquals(before, snapshot());
        assertEquals(0L, audits(invalid));
    }

    @Test
    void contactOnlyChangesItsOwnFieldsAndRejectsAStaleSharedDetailsVersion() throws Exception {
        seedDetails();
        String loginEmail = employee.accountId() + "@example.test";
        String before = snapshot();
        UUID stale = UUID.randomUUID();
        mvc.perform(contact(stale, 0))
                .andExpect(status().isConflict()).andExpect(view().name("org/personnel"))
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "contact"));
        assertEquals(before, snapshot());
        assertEquals(0L, audits(stale));

        UUID command = UUID.randomUUID();
        mvc.perform(contact(command, 1))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(returnTo("contact")));
        assertEquals("합성 새 주소", detail("address"));
        assertNull(detail("address_detail"));
        assertEquals("010-0000-5678", detail("mobile_phone"));
        assertEquals("contact@example.test", detail("contact_email"));
        assertEquals(ORIGINAL_ENGLISH, detail("english_name"));
        assertEquals("EXPERIENCED", detail("admission_type"));
        assertEquals(2L, version("employee_personal_details"));
        assertEquals(0L, employeeVersion());
        assertEquals(0L, rows("employee_personnel"));
        assertEquals(loginEmail, db.queryForObject("SELECT email FROM tna.tenant_account WHERE tenant_id=? AND id=?",
                String.class, tenant, employee.accountId()));
        assertEquals(1L, audits(command));

        mvc.perform(save("contact", UUID.randomUUID()).param("detailsVersion", "2").param("address", "합성 부분 수정"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(returnTo("contact")));
        assertEquals("합성 부분 수정", detail("address"));
        assertEquals("12345", detail("postal_code"));
        assertEquals("010-0000-5678", detail("mobile_phone"));
        assertEquals("contact@example.test", detail("contact_email"));
    }

    @Test
    void entriesAppendByTabAndPreserveLegacyFamilyData() throws Exception {
        seedDetails();
        UUID legacy = UUID.randomUUID();
        db.update("""
                INSERT INTO tna.employee_personal_entry
                    (tenant_id,id,employee_id,kind,title,detail,effective_from,revision,created_by)
                VALUES (?,?,?,'FAMILY','기존 합성 항목','기존 자유입력 원문',?,1,?)
                """, tenant, legacy, employee.employeeId(), today.minusDays(2), admin.accountId());
        UUID family = UUID.randomUUID();
        mvc.perform(family(family, "0"))
                .andExpect(status().isUnprocessableEntity()).andExpect(view().name("org/personnel"))
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "family"));
        assertEquals(1L, rows("employee_personal_entry"));
        assertEquals(0L, audits(family));
        family = UUID.randomUUID();
        mvc.perform(family(family, "2"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(returnTo("family")));
        assertEquals(2L, rows("employee_personal_entry"));
        assertEquals("기존 자유입력 원문", db.queryForObject("""
                SELECT detail FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND id=?
                """, String.class, tenant, employee.employeeId(), legacy));
        assertEquals("2명", db.queryForObject("""
                SELECT detail FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND title='자녀'
                """, String.class, tenant, employee.employeeId()));
        assertEquals(List.of("FAMILY", "FAMILY"), entryKinds());

        List<String> tabs = List.of("education", "qualification", "language");
        for (int index = 0; index < tabs.size(); index++) {
            String tab = tabs.get(index);
            mvc.perform(save(tab, UUID.randomUUID()).param("detailsVersion", Integer.toString(2 + index))
                            .param("title", "합성 이력 " + tab).param("detail", "합성 상세")
                            .param("effectiveFrom", today.toString()).param("effectiveTo", today.plusDays(1).toString()))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(returnTo(tab)));
        }
        assertEquals(List.of("FAMILY", "FAMILY", "EDUCATION", "QUALIFICATION", "LANGUAGE"), entryKinds());
        assertEquals(5L, version("employee_personal_details"));
        assertEquals("기존 합성 주소", detail("address"));
    }

    @Test
    void appointmentClosesTheOldRangeAtTheNewStartAndRejectsTheSameStart() throws Exception {
        UUID original = organization("ORIGINAL"), next = organization("NEXT");
        db.update("""
                INSERT INTO tna.employee_assignment
                    (tenant_id,id,employee_id,organization_id,valid_from,reason,created_by,updated_by)
                VALUES (?,?,?,?,?,'합성 기존 소속',?,?)
                """, tenant, UUID.randomUUID(), employee.employeeId(), original, today.minusDays(20),
                admin.accountId(), admin.accountId());
        LocalDate start = today.plusDays(2);
        UUID command = UUID.randomUUID();
        mvc.perform(assign(command).param("expectedVersion", "0")
                        .param("organizationId", next.toString()).param("validFrom", start.toString()))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/admin/employees/" + employee.employeeId()));
        assertEquals(start, db.queryForObject("""
                SELECT valid_to FROM tna.employee_assignment WHERE tenant_id=? AND employee_id=? AND organization_id=?
                """, LocalDate.class, tenant, employee.employeeId(), original));
        assertEquals(start, db.queryForObject("""
                SELECT valid_from FROM tna.employee_assignment WHERE tenant_id=? AND employee_id=? AND organization_id=?
                  AND valid_to IS NULL
                """, LocalDate.class, tenant, employee.employeeId(), next));
        assertEquals(1L, employeeVersion());
        assertEquals(1L, audits(command));
        mvc.perform(get(personnelPath()).with(as(admin)).accept(PAGE_JSON))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "basic"))
                .andExpect(ReactPageAssertions.data("/adminPersonnel/organizations/0/code", "NEXT"));
        mvc.perform(get(personnelPath()).with(as(admin)).param("tab", "appointments").accept(PAGE_JSON))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/adminPersonnel/tab", "appointments"))
                .andExpect(ReactPageAssertions.data("/employeeHeader/organizationName", "ORIGINAL"));

        UUID invalid = UUID.randomUUID();
        mvc.perform(assign(invalid).param("expectedVersion", "1")
                        .param("organizationId", original.toString()).param("validFrom", start.toString()))
                .andExpect(status().isUnprocessableEntity()).andExpect(view().name("org/employee"));
        assertEquals(2L, rows("employee_assignment"));
        assertEquals(0L, audits(invalid));
    }

    @Test
    void savesNamedFamilyAndStructuredEducationWithExistingHistoryVersions() throws Exception {
        UUID familyCommand = UUID.randomUUID();
        LocalDate birthDate = LocalDate.of(1984, 12, 19);
        mvc.perform(save("family", UUID.randomUUID()).param("detailsVersion", "0")
                        .param("relationship", "SPOUSE").param("familyName", "합성 가족 구성원")
                        .param("familyBirthDate", today.plusDays(1).toString()))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(save("family", familyCommand).param("detailsVersion", "0")
                        .param("relationship", "SPOUSE").param("familyName", "합성 가족 구성원")
                        .param("familyBirthDate", birthDate.toString()))
                .andExpect(status().isSeeOther());
        mvc.perform(get(personnelPath()).with(as(admin)).param("tab", "family").accept(PAGE_JSON))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/0/title", "배우자"))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/0/familyName", "합성 가족 구성원"))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/0/familyBirthDate", birthDate.toString()))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/0/effectiveFrom", today.toString()));
        mvc.perform(get("/admin/employees/bulk-edit").with(as(admin)).accept(PAGE_JSON)
                        .param("q", "P001").param("category", "family"))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/fields/familyBirthDate", birthDate.toString()))
                .andExpect(ReactPageAssertions.data("/personnelCategoryRows/0/cells/2", birthDate.toString()));
        String audit = db.queryForObject("""
                SELECT before_state::text || after_state::text FROM tna.org_audit_event
                WHERE tenant_id=? AND command_id=?
                """, String.class, tenant, familyCommand);
        assertFalse(audit.contains("합성 가족 구성원"));
        assertFalse(audit.contains(birthDate.toString()));

        UUID entry = db.queryForObject("""
                SELECT id FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND revision=1
                """, UUID.class, tenant, employee.employeeId());
        mvc.perform(save("family", UUID.randomUUID()).param("detailsVersion", "1")
                        .param("operation", "UPDATE").param("recordId", entry.toString())
                        .param("relationship", "SPOUSE").param("familyName", "합성 수정 가족"))
                .andExpect(status().isSeeOther());
        assertEquals("합성 가족 구성원", db.queryForObject("""
                SELECT family_name FROM tna.employee_personal_entry WHERE tenant_id=? AND id=?
                """, String.class, tenant, entry));
        assertEquals(2L, rows("employee_personal_entry"));

        mvc.perform(save("education", UUID.randomUUID()).param("detailsVersion", "2")
                        .param("title", "합성대학교").param("educationLevel", "BACHELOR")
                        .param("major", "합성공학").param("educationStatus", "GRADUATED")
                        .param("effectiveFrom", "2019-03-01").param("effectiveTo", "2023-02-28"))
                .andExpect(status().isSeeOther());
        mvc.perform(get(personnelPath()).with(as(admin)).param("tab", "education").accept(PAGE_JSON))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/1/educationLevel", "BACHELOR"))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/1/major", "합성공학"))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/1/educationStatus", "GRADUATED"));
    }

    @Test
    void searchPrioritizesNamesStartingWithTheTypedSyllable() throws Exception {
        member(tenant, "10001", "김담당", false);
        member(tenant, "90001", "담가상", false);
        mvc.perform(get("/admin/employees/personnel/search").with(as(admin)).param("q", "담"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].employeeNo").value("90001"))
                .andExpect(jsonPath("$.rows[1].employeeNo").value("10001"));
    }

    @Test
    void updatesAndDeletesHistoryWithoutChangingEarlierRevisions() throws Exception {
        mvc.perform(save("education", UUID.randomUUID()).param("detailsVersion", "0")
                        .param("title", "예전 학교").param("effectiveFrom", today.toString()))
                .andExpect(status().isSeeOther());
        UUID first = db.queryForObject("""
                SELECT id FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND revision=1
                """, UUID.class, tenant, employee.employeeId());
        UUID update = UUID.randomUUID();
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(save("education", update).param("detailsVersion", "1")
                            .param("operation", "UPDATE").param("recordId", first.toString())
                            .param("title", "수정된 학교").param("effectiveFrom", today.toString()))
                    .andExpect(status().isSeeOther());
        }
        assertEquals(1L, audits(update));
        mvc.perform(get(personnelPath()).with(as(admin)).accept(PAGE_JSON))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries/0/title", "수정된 학교"));
        assertEquals("예전 학교", db.queryForObject("""
                SELECT title FROM tna.employee_personal_entry WHERE tenant_id=? AND id=?
                """, String.class, tenant, first));

        UUID current = db.queryForObject("""
                SELECT id FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? AND revision=2
                """, UUID.class, tenant, employee.employeeId());
        mvc.perform(save("family", UUID.randomUUID()).param("detailsVersion", "2")
                        .param("operation", "DELETE").param("recordId", current.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(save("education", UUID.randomUUID()).param("detailsVersion", "1")
                        .param("operation", "DELETE").param("recordId", current.toString()))
                .andExpect(status().isConflict());
        mvc.perform(save("education", UUID.randomUUID()).param("detailsVersion", "2")
                        .param("operation", "DELETE").param("recordId", current.toString()))
                .andExpect(status().isSeeOther());
        assertEquals(3L, rows("employee_personal_entry"));
        assertEquals(3L, version("employee_personal_details"));
        mvc.perform(get(personnelPath()).with(as(admin)).accept(PAGE_JSON))
                .andExpect(ReactPageAssertions.data("/personalDetails/entries", List.of()));
    }

    @Test
    void rejectsBothSingleAndBatchAppointmentChangesInPersonnel() throws Exception {
        UUID org = organization("NEXT");
        LocalDate start = today.plusDays(2);
        mvc.perform(assign(UUID.randomUUID()).param("expectedVersion", "0")
                        .param("organizationId", org.toString()).param("validFrom", start.toString()))
                .andExpect(status().isSeeOther());
        UUID scheduled = db.queryForObject("""
                SELECT id FROM tna.employee_assignment WHERE tenant_id=? AND employee_id=?
                """, UUID.class, tenant, employee.employeeId());
        for (String operation : List.of("CREATE", "UPDATE", "DELETE")) {
            mvc.perform(save("appointments", UUID.randomUUID()).param("employeeVersion", "1")
                            .param("operation", operation).param("recordId", scheduled.toString()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(batch(UUID.randomUUID(), List.of(Map.of("tab", "appointments", "operation", "DELETE",
                        "recordId", scheduled)), "")).andExpect(status().isForbidden());
        assertEquals(1L, rows("employee_assignment"));
        mvc.perform(get(personnelPath()).with(as(admin)).param("tab", "appointments").accept(PAGE_JSON))
                .andExpect(ReactPageAssertions.data("/personalDetails/appointments/0/organizationName", "NEXT"))
                .andExpect(ReactPageAssertions.data("/personalDetails/appointments/0/editable", false));
    }

    private MockHttpServletRequestBuilder assign(UUID command) {
        return post("/admin/employees/" + employee.employeeId() + "/assignments").with(as(admin)).with(csrf())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(PAGE_JSON)
                .param("reason", "합성 소속 배정 검증").param("commandId", command.toString());
    }

    @Test
    void tabWritesRequireCsrfAndCurrentAdministrationAndDoNotResolveForeignEmployees() throws Exception {
        UUID command = UUID.randomUUID();
        var foreign = member(companyId(), "P001", "합성 타사 사원", false);
        mvc.perform(post(personnelPath() + "/tabs/contact").with(as(admin)))
                .andExpect(status().isForbidden());
        mvc.perform(post(personnelPath() + "/tabs/contact").with(as(employee)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/employees/{id}/personnel/tabs/contact", foreign.employeeId())
                        .with(as(admin)).with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("detailsVersion", "0").param("address", "타사 변경 테스트")
                        .param("reason", "합성 테넌트 검증").param("commandId", command.toString()))
                .andExpect(status().isNotFound());
        assertEquals(0L, audits(command));
    }

    private MockHttpServletRequestBuilder basic(UUID command, long detailsVersion, String months, String photoAction, String photo) {
        return save("basic", command).param("employeeVersion", "0").param("personnelVersion", "0")
                .param("detailsVersion", Long.toString(detailsVersion))
                .param("displayName", SAVED_NAME).param("joinedOn", today.minusYears(1).toString())
                .param("leftOn", today.plusMonths(4).toString()).param("birthDate", today.minusYears(28).toString())
                .param("gradeName", "합성 선임").param("positionName", "합성 팀원").param("jobName", "합성 직무")
                .param("employmentStatus", "ON_LEAVE").param("effectiveFrom", today.toString())
                .param("photoAction", photoAction).param("photoData", photo)
                .param("admissionType", "NEW").param("recognizedMonths", months).param("groupJoinedOn", "")
                .param("englishName", SAVED_ENGLISH).param("maritalStatus", "NO").param("marriedOn", "")
                .param("veteranStatus", "UNKNOWN").param("disabilityStatus", "NO")
                .param("militaryStatus", "EXEMPT").param("militaryBranch", "");
    }

    private MockHttpServletRequestBuilder contact(UUID command, long version) {
        return save("contact", command).param("detailsVersion", Long.toString(version))
                .param("postalCode", "12345").param("address", "합성 새 주소").param("addressDetail", "")
                .param("mobilePhone", "010-0000-5678").param("contactEmail", "contact@example.test");
    }

    private MockHttpServletRequestBuilder family(UUID command, String count) {
        return save("family", command).param("detailsVersion", "1").param("relationship", "CHILD").param("count", count)
                .param("effectiveFrom", today.toString()).param("effectiveTo", "");
    }

    private MockHttpServletRequestBuilder save(String tab, UUID command) {
        return post(personnelPath() + "/tabs/" + tab).with(as(admin)).with(csrf())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(PAGE_JSON)
                .param("reason", "합성 탭 저장 검증").param("commandId", command.toString());
    }

    private String personnelPath() { return "/admin/employees/" + employee.employeeId() + "/personnel"; }

    private String returnTo(String tab) { return personnelPath() + "?tab=" + tab + "&saved"; }

    private UUID companyId() {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 인사 회사')",
                id, "ADMIN-PERSONNEL-" + id);
        return id;
    }

    private TnaPrincipal member(UUID company, String number, String name, boolean manager) {
        UUID id = UUID.randomUUID(), account = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                company, id, number, name, today.minusYears(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,'synthetic-unused')",
                company, account, id, account + "@example.test");
        Set<String> roles = manager ? Set.of("EMPLOYEE", "ATTENDANCE_ADMIN") : Set.of("EMPLOYEE");
        roles.forEach(role -> db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)",
                company, account, role));
        return new TnaPrincipal(company, account, id, 1, roles, Instant.now());
    }

    private UUID organization(String code) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO tna.organization(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,?,?,?,?)",
                tenant, id, code, code, admin.accountId(), admin.accountId());
        return id;
    }

    private void seedDetails() {
        db.update("""
                INSERT INTO tna.employee_personal_details
                    (tenant_id,employee_id,admission_type,english_name,postal_code,address,address_detail,mobile_phone,version,updated_by)
                VALUES (?,?,'EXPERIENCED',?,'01234','기존 합성 주소','기존 합성 상세','010-0000-1234',1,?)
                """, tenant, employee.employeeId(), ORIGINAL_ENGLISH, admin.accountId());
    }

    private long employeeVersion() {
        return db.queryForObject("SELECT version FROM tna.employee WHERE tenant_id=? AND id=?",
                Long.class, tenant, employee.employeeId());
    }

    private long version(String table) {
        return db.queryForObject("SELECT version FROM tna." + table + " WHERE tenant_id=? AND employee_id=?",
                Long.class, tenant, employee.employeeId());
    }

    private long rows(String table) {
        return db.queryForObject("SELECT count(*) FROM tna." + table + " WHERE tenant_id=? AND employee_id=?",
                Long.class, tenant, employee.employeeId());
    }

    private String detail(String field) {
        return db.queryForObject("SELECT " + field + " FROM tna.employee_personal_details WHERE tenant_id=? AND employee_id=?",
                String.class, tenant, employee.employeeId());
    }

    private long audits(UUID command) {
        return db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?",
                Long.class, tenant, command);
    }

    private List<String> entryKinds() {
        return db.queryForList("SELECT kind FROM tna.employee_personal_entry WHERE tenant_id=? AND employee_id=? ORDER BY revision",
                String.class, tenant, employee.employeeId());
    }

    private String snapshot() {
        UUID id = employee.employeeId();
        return db.queryForObject("""
                SELECT jsonb_build_object(
                    'employee',(SELECT to_jsonb(e) FROM tna.employee e WHERE tenant_id=? AND id=?),
                    'personnel',(SELECT to_jsonb(p) FROM tna.employee_personnel p WHERE tenant_id=? AND employee_id=?),
                    'details',(SELECT to_jsonb(d) FROM tna.employee_personal_details d WHERE tenant_id=? AND employee_id=?),
                    'status',(SELECT jsonb_agg(to_jsonb(s) ORDER BY revision) FROM tna.employee_employment_status s
                        WHERE tenant_id=? AND employee_id=?),
                    'session',(SELECT auth_version FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?))::text
                """, String.class, tenant, id, tenant, id, tenant, id, tenant, id, tenant, id);
    }

    private static RequestPostProcessor as(TnaPrincipal actor) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
    }
}
