package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class LegalEntityWebIT {
    private static final String PAGE = "application/vnd.worklog.page+json";
    @Autowired MockMvc mvc;
    private JdbcTemplate db;
    private LocalDate today;
    private TnaPrincipal admin;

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
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        admin = member(company("합성 법인 회사"), "ADMIN", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
    }

    @Test
    void unregisteredCompanyGetsAnEmptyFormAndTheFirstSaveCreatesVersionZero() throws Exception {
        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE))
                .andExpect(status().isOk()).andExpect(view().name("org/legal-entity"))
                .andExpect(ReactPageAssertions.page()).andExpect(ReactPageAssertions.csrf())
                .andExpect(ReactPageAssertions.data("/legalEntity/expectedVersion", null))
                .andExpect(ReactPageAssertions.data("/legalEntity/latest", null))
                .andExpect(ReactPageAssertions.data("/legalEntity/reason", ""))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows", List.of()))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/page", 1))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/hasNext", false))
                .andExpect(ReactPageAssertions.data("/legalEntity/saved", false))
                .andExpect(ReactPageAssertions.dataPresent("/legalEntity/commandId"));
        mvc.perform(save(admin, null, "합성 주식회사", "123-45-67890", "합성 대표", "법인 최초 등록"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/admin/legal-entity?saved=true"));
        assertEquals(Map.of("name", "합성 주식회사", "business_number", "123-45-67890",
                "representative_name", "합성 대표", "version", 0L), stored(admin.tenantId()));
        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE).param("saved", "true"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/legalEntity/saved", true))
                .andExpect(ReactPageAssertions.data("/legalEntity/name", "합성 주식회사"))
                .andExpect(ReactPageAssertions.data("/legalEntity/businessNumber", "123-45-67890"))
                .andExpect(ReactPageAssertions.data("/legalEntity/representativeName", "합성 대표"))
                .andExpect(ReactPageAssertions.data("/legalEntity/expectedVersion", 0))
                .andExpect(ReactPageAssertions.data("/legalEntity/latest/version", 0));
    }

    @Test
    void anUpdateIncrementsTheVersionAndBlankOptionalFieldsAreCleared() throws Exception {
        mvc.perform(save(admin, null, "합성 주식회사", "1234567890", "합성 대표", "법인 최초 등록"))
                .andExpect(status().isSeeOther());
        assertEquals("123-45-67890", stored(admin.tenantId()).get("business_number"));
        mvc.perform(save(admin, 0L, "  합성 홀딩스  ", " ", " ", "법인명 변경"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/admin/legal-entity?saved=true"));
        var row = stored(admin.tenantId());
        assertEquals("합성 홀딩스", row.get("name"));
        assertNull(row.get("business_number"));
        assertNull(row.get("representative_name"));
        assertEquals(1L, row.get("version"));
        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/type", "UPDATED"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/name", "합성 홀딩스"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/businessNumber", null))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/actorName", "합성 ADMIN"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/reason", "법인명 변경"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/1/type", "REGISTERED"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/1/name", "합성 주식회사"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/1/businessNumber", "123-45-67890"))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/1/representativeName", "합성 대표"))
                .andExpect(result -> {
                    var rows = ReactPageAssertions.envelope(result).at("/data/legalEntity/history/rows");
                    assertEquals(2, rows.size());
                    assertFalse(Instant.parse(rows.get(0).get("occurredAt").asString())
                            .isBefore(Instant.parse(rows.get(1).get("occurredAt").asString())));
                    assertNotEquals(rows.get(0).get("id"), rows.get(1).get("id"));
                });
    }

    @Test
    void aStaleOrMissingVersionConflictsAndKeepsTheInputBesideTheLatestValues() throws Exception {
        mvc.perform(save(admin, 0L, "없는 법인", "", "", "등록 전 수정")).andExpect(status().isConflict());
        assertNull(stored(admin.tenantId()));
        mvc.perform(save(admin, null, "합성 주식회사", "", "", "법인 최초 등록")).andExpect(status().isSeeOther());
        mvc.perform(save(admin, 0L, "최신 법인", "", "", "다른 담당자 변경")).andExpect(status().isSeeOther());
        for (Long stale : new Long[]{0L, null}) {
            mvc.perform(save(admin, stale, "뒤늦은 법인", "111-22-33333", "뒤늦은 대표", "늦은 변경"))
                    .andExpect(status().isConflict()).andExpect(view().name("org/legal-entity"))
                    .andExpect(ReactPageAssertions.dataPresent("/error"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/name", "뒤늦은 법인"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/businessNumber", "111-22-33333"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/representativeName", "뒤늦은 대표"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/reason", "늦은 변경"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/expectedVersion", stale == null ? null : stale.intValue()))
                    .andExpect(ReactPageAssertions.data("/legalEntity/latest/name", "최신 법인"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/latest/version", 1))
                    .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/name", "최신 법인"));
        }
        assertEquals("최신 법인", stored(admin.tenantId()).get("name"));
    }

    @Test
    void invalidInputIsRejectedWithTheInputPreserved() throws Exception {
        for (String number : new String[]{"123-45-6789", "12345678901", "123-45-6789a", "---"}) {
            mvc.perform(save(admin, null, "합성 주식회사", number, "", "법인 최초 등록"))
                    .andExpect(status().isUnprocessableEntity()).andExpect(view().name("org/legal-entity"))
                    .andExpect(ReactPageAssertions.dataPresent("/error"))
                    .andExpect(ReactPageAssertions.data("/legalEntity/businessNumber", number));
        }
        mvc.perform(save(admin, null, " ", "", "", "법인 최초 등록")).andExpect(status().isUnprocessableEntity());
        mvc.perform(save(admin, null, "합성 주식회사", "", "대".repeat(61), "법인 최초 등록"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(save(admin, null, "합성 주식회사", "", "", "  "))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(ReactPageAssertions.data("/legalEntity/name", "합성 주식회사"));
        assertNull(stored(admin.tenantId()));
    }

    @Test
    void anotherCompanyCannotSeeOrChangeTheEntity() throws Exception {
        mvc.perform(save(admin, null, "A 주식회사", "", "", "법인 최초 등록")).andExpect(status().isSeeOther());
        var other = member(company("다른 합성 회사"), "ADMIN", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
        mvc.perform(as(get("/admin/legal-entity"), other).accept(PAGE))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/legalEntity/latest", null))
                .andExpect(ReactPageAssertions.data("/legalEntity/expectedVersion", null))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows", List.of()));
        mvc.perform(save(other, null, "B 주식회사", "", "", "법인 최초 등록")).andExpect(status().isSeeOther());
        assertEquals("A 주식회사", stored(admin.tenantId()).get("name"));
        assertEquals("B 주식회사", stored(other.tenantId()).get("name"));
    }

    @Test
    void aSaveIsAuditedOnceAndAnExactReplayIsIdempotent() throws Exception {
        UUID command = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(as(post("/admin/legal-entity"), admin).with(csrf()).param("commandId", command.toString())
                            .param("name", "합성 주식회사").param("businessNumber", "1234567890").param("reason", "법인 최초 등록"))
                    .andExpect(status().isSeeOther());
        }
        var audits = db.queryForList("""
                SELECT action,target_kind,target_id,reason,after_state->>'businessNumber' AS business_number
                FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                """, admin.tenantId(), command);
        assertEquals(1, audits.size());
        assertEquals(Map.of("action", "LEGAL_ENTITY_SAVE", "target_kind", "LEGAL_ENTITY", "target_id", admin.tenantId(),
                "reason", "법인 최초 등록", "business_number", "123-45-67890"), audits.getFirst());
        assertEquals(0L, stored(admin.tenantId()).get("version"));
        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(1,
                        ReactPageAssertions.envelope(result).at("/data/legalEntity/history/rows").size()));
    }

    @Test
    void legalHistoryPagesActualSavedChangesWithoutInventingOlderRows() throws Exception {
        mvc.perform(save(admin, null, "합성 법인 0", "", "", "최초 등록")).andExpect(status().isSeeOther());
        for (long version = 0; version < 25; version++) {
            mvc.perform(save(admin, version, "합성 법인 " + (version + 1), "", "", "변경 " + (version + 1)))
                    .andExpect(status().isSeeOther());
        }

        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE).param("historyPage", "1"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/legalEntity/history/hasNext", true))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/name", "합성 법인 25"))
                .andExpect(result -> assertEquals(25,
                        ReactPageAssertions.envelope(result).at("/data/legalEntity/history/rows").size()));
        mvc.perform(as(get("/admin/legal-entity"), admin).accept(PAGE).param("historyPage", "2"))
                .andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/legalEntity/history/page", 2))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/hasNext", false))
                .andExpect(ReactPageAssertions.data("/legalEntity/history/rows/0/name", "합성 법인 0"))
                .andExpect(result -> assertEquals(1,
                        ReactPageAssertions.envelope(result).at("/data/legalEntity/history/rows").size()));
    }

    @Test
    void anEmployeeWithoutTheAdministratorRoleIsForbidden() throws Exception {
        var employee = member(admin.tenantId(), "E001", Set.of("EMPLOYEE"));
        mvc.perform(as(get("/admin/legal-entity"), employee).accept(PAGE)).andExpect(status().isForbidden());
        mvc.perform(save(employee, null, "합성 주식회사", "", "", "법인 최초 등록")).andExpect(status().isForbidden());
        assertNull(stored(admin.tenantId()));
    }

    private MockHttpServletRequestBuilder save(TnaPrincipal actor, Long expectedVersion, String name,
            String businessNumber, String representativeName, String reason) {
        var request = as(post("/admin/legal-entity"), actor).with(csrf()).accept(PAGE)
                .param("commandId", UUID.randomUUID().toString()).param("name", name).param("businessNumber", businessNumber)
                .param("representativeName", representativeName).param("reason", reason);
        return expectedVersion == null ? request : request.param("expectedVersion", expectedVersion.toString());
    }

    private Map<String, Object> stored(UUID tenant) {
        var rows = db.queryForList("""
                SELECT name,business_number,representative_name,version FROM tna.legal_entity WHERE tenant_id=?
                """, tenant);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private UUID company(String name) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,?)", id, "LEGAL-" + id, name);
        return id;
    }

    private TnaPrincipal member(UUID tenant, String number, Set<String> roles) {
        UUID employee = UUID.randomUUID(), account = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                tenant, employee, number, "합성 " + number, today.minusYears(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, account, employee, account + "@example.test", "synthetic-legal-entity-hash");
        for (String role : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, account, role);
        return new TnaPrincipal(tenant, account, employee, 1, roles, Instant.now());
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, TnaPrincipal actor) {
        return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList())));
    }
}
