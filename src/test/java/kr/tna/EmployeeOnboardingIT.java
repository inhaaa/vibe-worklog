package kr.tna;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeOnboardingMapper;
import kr.tna.schedule.ScheduleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class EmployeeOnboardingIT {
    private static final String PATH = "/admin/employees/onboarding";
    private static final String HIRING = "/admin/employees/hiring";
    private static final String APPOINTMENTS = "/admin/employees/appointments";
    private static final String APPOINTMENT_TYPES = "/admin/employees/appointment-types";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Autowired MockMvc mvc;
    @MockitoSpyBean ScheduleMapper schedules;
    @MockitoSpyBean EmployeeOnboardingMapper onboardingMapper;
    private JdbcTemplate database;
    private TnaPrincipal manager;
    private UUID organization;
    private UUID schedule;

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
    void seedCompany() {
        database = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        manager = member(UUID.randomUUID(), "ATTENDANCE_ADMIN");
        UUID tenant = manager.tenantId(), actor = manager.accountId();
        organization = UUID.randomUUID();
        schedule = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        database.update("INSERT INTO tna.organization(tenant_id,id,code,name,created_by,updated_by) VALUES(?,?,?,?,?,?)",
                tenant, organization, "ORG", "합성 조직", actor, actor);
        database.update("INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by) VALUES(?,?,?,?,?,?)",
                tenant, template, "REGULAR", "합성 고정 근무", actor, actor);
        database.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES(?,?,?,1,?,?,?)",
                tenant, schedule, template, TODAY, "합성 준비", actor);
    }

    @Test
    void hiringHandsOffOnceAndAppointmentConfirmsTheReservedNumber() throws Exception {
        var hired = mvc.perform(auth(post(PATH + "/hiring"), manager)
                        .param("displayName", "합성 채용 사원").param("joinedOn", TODAY.toString())
                        .param("birthDate", "1995-04-01").param("commandId", UUID.randomUUID().toString())
                        .param("reason", "채용 확정"))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        UUID draft = UUID.fromString(hired.substring((HIRING + "/").length()));
        var appointment = APPOINTMENTS + "/" + draft;
        mvc.perform(auth(get(APPOINTMENTS), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/rows", java.util.List.of()));
        mvc.perform(auth(post(PATH + "/appointments/{id}/confirm", draft), manager)
                        .param("expectedVersion", "0").param("commandId", UUID.randomUUID().toString())
                        .param("reason", "미전달 반례")).andExpect(status().isConflict());
        UUID handoff = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(auth(post(PATH + "/hiring/{id}/handoff", draft), manager)
                            .param("expectedVersion", "0").param("commandId", handoff.toString())
                            .param("reason", "발령 요청"))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(appointment));
        }
        assertEquals(1, count("employee"));
        assertEquals(0, count("employee_assignment"));
        String number = database.queryForObject(
                "SELECT reserved_employee_no FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), draft);
        assertTrue(number.startsWith(String.format(Locale.ROOT, "%02d", TODAY.getYear() % 100)));
        mvc.perform(auth(get(appointment), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/reservedEmployeeNo", number));
        mvc.perform(auth(post("/admin/employees"), manager)
                        .param("employeeNo", number).param("joinedOn", TODAY.toString()).param("displayName", "예약 충돌")
                        .param("active", "true").param("reason", "예약 사번 충돌")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isConflict());
        UUID confirm = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(auth(post(PATH + "/appointments/{id}/confirm", draft), manager)
                            .param("expectedVersion", "1").param("commandId", confirm.toString())
                            .param("organizationId", organization.toString()).param("scheduleVersionId", schedule.toString())
                            .param("expectedOrganizationVersion", "0").param("expectedTemplateVersion", "0")
                            .param("reason", "최초 발령"))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(appointment));
        }
        assertEquals(2, count("employee"));
        assertEquals(1, count("employee_assignment"));
        assertEquals(1, count("schedule_assignment"));
        mvc.perform(auth(get(appointment), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/employeeNo", number));
    }

    @Test
    void savedLegacyHiringModesDoNotAffectHiringOrTransferToEmployeeDetails() throws Exception {
        UUID tenant = manager.tenantId();
        database.update("""
                INSERT INTO tna.appointment_type_policy(tenant_id,code,fields,version,updated_by)
                VALUES (?,'HIRE','{"displayName":"REQUIRED","joinedOn":"REQUIRED","birthDate":"REQUIRED",
                        "leftOn":"REQUIRED","organizationId":"REQUIRED","scheduleVersionId":"REQUIRED"}',1,?)
                """, tenant, manager.accountId());
        var result = mvc.perform(auth(get(HIRING), manager)).andExpect(status().isOk()).andReturn();
        var visiblePolicy = ReactPageAssertions.envelope(result).at("/data/onboarding/appointmentTypes/0/fields");
        assertEquals(2, visiblePolicy.size());
        assertEquals("REQUIRED", visiblePolicy.path("organizationId").asString());
        assertEquals("REQUIRED", visiblePolicy.path("scheduleVersionId").asString());

        String hired = mvc.perform(auth(post(PATH + "/hiring"), manager)
                        .param("displayName", "합성 신규 사원").param("joinedOn", TODAY.toString())
                        .param("birthDate", "1995-04-01").param("englishName", "Synthetic Hire")
                        .param("hireType", "EXPERIENCED").param("groupJoinedOn", TODAY.minusDays(5).toString())
                        .param("recognizedCareerMonths", "18").param("commandId", UUID.randomUUID().toString())
                        .param("reason", "채용 확정"))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        UUID draft = UUID.fromString(hired.substring((HIRING + "/").length()));
        mvc.perform(auth(post(PATH + "/hiring/{id}/handoff", draft), manager)
                        .param("expectedVersion", "0").param("commandId", UUID.randomUUID().toString())
                        .param("reason", "발령 요청")).andExpect(status().isSeeOther());
        mvc.perform(auth(post(PATH + "/appointments/{id}/confirm", draft), manager)
                        .param("expectedVersion", "1").param("commandId", UUID.randomUUID().toString())
                        .param("organizationId", organization.toString()).param("scheduleVersionId", schedule.toString())
                        .param("expectedOrganizationVersion", "0").param("expectedTemplateVersion", "0")
                        .param("reason", "최초 발령")).andExpect(status().isSeeOther());

        assertEquals(1, database.queryForObject("""
                SELECT count(*) FROM tna.employee_personal_details d JOIN tna.employee_onboarding o
                  ON o.tenant_id=d.tenant_id AND o.employee_id=d.employee_id
                WHERE o.tenant_id=? AND o.id=? AND d.english_name='Synthetic Hire' AND d.admission_type='EXPERIENCED'
                  AND d.group_joined_on=? AND d.recognized_months=18
                """, Integer.class, tenant, draft, TODAY.minusDays(5)));
    }

    @Test
    void appointmentTypeBatchRejectsAnyStaleTypeAndReplaysTheSameMutationOnce() throws Exception {
        UUID tenant = manager.tenantId();
        String transfer = """
                {"code":"TRANSFER","expectedVersion":0,"fields":{"organizationId":"REQUIRED","jobName":"OPTIONAL"}}
                """;
        String jobChange = """
                {"code":"JOB_CHANGE","expectedVersion":%s,"fields":{"jobName":"REQUIRED","gradeName":"OPTIONAL"}}
                """;
        UUID command = UUID.randomUUID();
        mvc.perform(auth(post(APPOINTMENT_TYPES), manager).contentType(MediaType.APPLICATION_JSON)
                        .content(appointmentTypeBatch(command, transfer, jobChange.formatted(1))))
                .andExpect(status().isConflict());
        assertEquals(0, count("appointment_type_policy"));

        mvc.perform(auth(post(APPOINTMENT_TYPES), manager).contentType(MediaType.APPLICATION_JSON)
                        .content(appointmentTypeBatch(command, transfer, jobChange.formatted(0))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.types[1].version").value(1));
        mvc.perform(auth(post(APPOINTMENT_TYPES), manager).contentType(MediaType.APPLICATION_JSON)
                        .content(appointmentTypeBatch(command, jobChange.formatted(0), transfer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.types[2].version").value(1));

        assertEquals(2, count("appointment_type_policy"));
        assertEquals(2, database.queryForObject("""
                SELECT jsonb_array_length(after_state) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                  AND action='APPOINTMENT_TYPE_BATCH_UPDATE'
                """, Integer.class, tenant, command));
    }

    private static String appointmentTypeBatch(UUID command, String first, String second) {
        return "{\"commandId\":\"" + command + "\",\"types\":[" + first + "," + second + "]}";
    }

    @Test
    void blankWorkflowNotesKeepTheLastAuthoredNoteAndUseAnInternalAuditReason() throws Exception {
        String hired = mvc.perform(auth(post(PATH + "/hiring"), manager)
                        .param("displayName", "합성 신규 사원").param("joinedOn", TODAY.toString())
                        .param("birthDate", "1995-04-01").param("commandId", UUID.randomUUID().toString())
                        .param("reason", "채용자 등록"))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        UUID draft = UUID.fromString(hired.substring((HIRING + "/").length()));
        UUID handoff = UUID.randomUUID();
        mvc.perform(auth(post(PATH + "/hiring/{id}/handoff", draft), manager)
                        .param("expectedVersion", "0").param("commandId", handoff.toString()))
                .andExpect(status().isSeeOther());
        mvc.perform(auth(post(PATH + "/hiring/{id}/handoff", draft), manager)
                        .param("expectedVersion", "0").param("commandId", handoff.toString()).param("reason", "  "))
                .andExpect(status().isSeeOther());

        UUID confirm = UUID.randomUUID();
        mvc.perform(auth(post(PATH + "/appointments/{id}/confirm", draft), manager)
                        .param("expectedVersion", "1").param("commandId", confirm.toString())
                        .param("organizationId", organization.toString()).param("scheduleVersionId", schedule.toString())
                        .param("expectedOrganizationVersion", "0").param("expectedTemplateVersion", "0"))
                .andExpect(status().isSeeOther());

        var result = mvc.perform(auth(get(APPOINTMENTS + "/{id}", draft), manager)).andExpect(status().isOk()).andReturn();
        var detail = ReactPageAssertions.envelope(result).at("/data/onboarding/detail");
        assertEquals("채용자 등록", detail.path("note").asString());
        assertTrue(detail.path("decisionReason").isNull() || detail.path("decisionReason").isMissingNode());
        assertEquals("최초 발령 확정", database.queryForObject("""
                SELECT reason FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                  AND after_state->>'noteProvided'='false'
                """, String.class, manager.tenantId(), confirm));
    }

    @Test
    void existingEmployeeAppointmentHistoryHidesTheInternalAuditReason() throws Exception {
        UUID command = UUID.randomUUID();
        mvc.perform(auth(post(APPOINTMENTS + "/new"), manager).contentType(MediaType.APPLICATION_JSON).content("""
                        {"type":"TRANSFER","employeeId":"%s","expectedVersion":0,"expectedPersonnelVersion":0,
                         "effectiveOn":"%s","organizationId":"%s","commandId":"%s"}
                        """.formatted(manager.employeeId(), TODAY, organization, command)))
                .andExpect(status().isOk());

        var result = mvc.perform(auth(get(APPOINTMENTS + "/new"), manager)).andExpect(status().isOk()).andReturn();
        var row = ReactPageAssertions.envelope(result).at("/data/employeeAppointment/confirmed/0");
        assertEquals("TRANSFER", row.path("type").asString());
        assertTrue(row.path("reason").isNull() || row.path("reason").isMissingNode());
        assertEquals("재직자 발령 확정", database.queryForObject("""
                SELECT reason FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                  AND after_state->>'noteProvided'='false'
                """, String.class, manager.tenantId(), command));
    }

    @Test
    void unusedFirstAppointmentReturnsToPendingAndRestoresTheSamePersonAndAccount() throws Exception {
        UUID draft = create(TODAY);
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isSeeOther());
        UUID tenant = manager.tenantId();
        UUID employee = database.queryForObject("SELECT employee_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, tenant, draft);
        UUID account = database.queryForObject("SELECT id FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?",
                UUID.class, tenant, employee);
        String number = database.queryForObject("SELECT employee_no FROM tna.employee WHERE tenant_id=? AND id=?",
                String.class, tenant, employee);
        String detail = APPOINTMENTS + "/" + draft;
        mvc.perform(auth(get(detail), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/cancelAllowed", true));

        UUID command = UUID.randomUUID();
        String cancel = PATH + "/appointments/" + draft + "/cancel";
        mvc.perform(auth(post(cancel), manager).param("expectedVersion", "0").param("commandId", command.toString()))
                .andExpect(status().isConflict());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(auth(post(cancel), manager).param("expectedVersion", "1").param("commandId", command.toString()))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(detail));
        }

        mvc.perform(auth(get(detail), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/state", "PLANNED"))
                .andExpect(ReactPageAssertions.data("/onboarding/detail/appointmentPending", true))
                .andExpect(ReactPageAssertions.data("/onboarding/detail/reservedEmployeeNo", number))
                .andExpect(ReactPageAssertions.data("/onboarding/detail/cancelAllowed", false));
        assertEquals(1, database.queryForObject("""
                SELECT count(*) FROM tna.employee_onboarding o
                JOIN tna.employee e ON e.tenant_id=o.tenant_id AND e.id=o.reusable_employee_id
                JOIN tna.tenant_account a ON a.tenant_id=e.tenant_id AND a.employee_id=e.id
                JOIN tna.employee_assignment oa ON oa.tenant_id=e.tenant_id AND oa.employee_id=e.id
                JOIN tna.schedule_assignment sa ON sa.tenant_id=e.tenant_id AND sa.employee_id=e.id
                WHERE o.tenant_id=? AND o.id=? AND e.appointment_cancelled AND NOT e.active
                    AND NOT a.active AND a.activation_expires_at IS NULL AND a.auth_version=2
                    AND oa.valid_from=oa.valid_to AND sa.valid_from=sa.valid_to
                """, Integer.class, manager.tenantId(), draft));
        assertEquals(1, database.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND target_id=? AND action='ONBOARDING_CANCEL'
                """, Integer.class, manager.tenantId(), draft));
        assertEquals(0, count("effective_schedule_assignment"));

        mvc.perform(auth(post(PATH + "/hiring/{id}/changes", draft), manager)
                        .param("displayName", "수정 합성 입사자").param("joinedOn", TODAY.toString())
                        .param("birthDate", "1995-04-01").param("expectedVersion", "2")
                        .param("commandId", UUID.randomUUID().toString())).andExpect(status().isSeeOther());
        mvc.perform(confirmAppointment(draft, 3)).andExpect(status().isSeeOther());
        assertEquals(employee, database.queryForObject("SELECT employee_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, tenant, draft));
        assertEquals(account, database.queryForObject("SELECT id FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?",
                UUID.class, tenant, employee));
        assertEquals("수정 합성 입사자", database.queryForObject("SELECT display_name FROM tna.employee WHERE tenant_id=? AND employee_no=?",
                String.class, tenant, number));
        assertEquals(2, count("employee"));
        assertEquals(1, count("effective_schedule_assignment"));

        mvc.perform(auth(post(cancel), manager).param("expectedVersion", "4").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther());
        mvc.perform(confirmAppointment(draft, 5)).andExpect(status().isSeeOther());
        assertEquals(1, count("effective_schedule_assignment"));
        String password = "합성 onboarding acceptance 41!";
        mvc.perform(post("/first-login").with(csrf())
                        .param("companyCode", "ONB-" + tenant.toString().toUpperCase(Locale.ROOT)).param("employeeNo", number)
                        .param("birthDate", "1995-04-01").param("password", password).param("confirmation", password))
                .andExpect(redirectedUrl("/login?activated"));
        mvc.perform(auth(post(cancel), manager).param("expectedVersion", "6").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isConflict());
    }

    @Test
    void hiringBatchReservesWithoutSendingAndRollsBackOnAStaleRow() throws Exception {
        UUID first = create(TODAY.plusDays(1)), second = create(TODAY.plusDays(1));
        UUID command = UUID.randomUUID();
        mvc.perform(hiringBatch("GENERATE_NUMBER", command, first, 0, second, 1)).andExpect(status().isConflict());
        assertEquals(0, database.queryForObject("""
                SELECT count(*) FROM tna.employee_onboarding WHERE tenant_id=? AND reserved_employee_no IS NOT NULL
                """, Integer.class, manager.tenantId()));
        mvc.perform(hiringBatch("SEND_TO_APPOINTMENTS", UUID.randomUUID(), first, 0, second, 0))
                .andExpect(status().isUnprocessableContent());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(hiringBatch("GENERATE_NUMBER", command, first, 0, second, 0))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(HIRING + "?state=PLANNED"));
        }
        mvc.perform(auth(get(HIRING + "/{id}", first), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/appointmentPending", false))
                .andExpect(ReactPageAssertions.dataPresent("/onboarding/detail/reservedEmployeeNo"));
        mvc.perform(auth(get(APPOINTMENTS), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/rows", java.util.List.of()));

        mvc.perform(hiringBatch("SEND_TO_APPOINTMENTS", UUID.randomUUID(), first, 1, second, 1))
                .andExpect(status().isSeeOther());
        mvc.perform(auth(get(APPOINTMENTS + "/{id}", first), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/appointmentPending", true));
        mvc.perform(confirmAppointment(first, 2)).andExpect(status().isSeeOther());
        mvc.perform(hiringBatch("DELETE", UUID.randomUUID(), second, 2, first, 3)).andExpect(status().isConflict());
        mvc.perform(hiringBatch("DELETE", UUID.randomUUID(), second, 2, null, 0)).andExpect(status().isSeeOther());
        mvc.perform(auth(get(HIRING + "/{id}", second), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/detail/state", "WITHDRAWN"))
                .andExpect(ReactPageAssertions.data("/onboarding/rows/0/id", first.toString()));
    }

    @Test
    void reconfirmDoesNotOverwriteContactDetailsAddedAfterCancellation() throws Exception {
        UUID draft = create(TODAY.plusDays(1));
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isSeeOther());
        UUID tenant = manager.tenantId();
        UUID employee = database.queryForObject("SELECT employee_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, tenant, draft);
        mvc.perform(auth(post(PATH + "/appointments/{id}/cancel", draft), manager)
                        .param("expectedVersion", "1").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther());
        database.update("""
                INSERT INTO tna.employee_personal_details(tenant_id,employee_id,version,updated_by,contact_email)
                VALUES (?,?,1,?,'after-cancel@example.test')
                """, tenant, employee, manager.accountId());

        mvc.perform(confirmAppointment(draft, 2)).andExpect(status().isConflict());
        assertEquals("after-cancel@example.test", database.queryForObject("""
                SELECT contact_email FROM tna.employee_personal_details WHERE tenant_id=? AND employee_id=?
                """, String.class, tenant, employee));
        assertEquals(0, count("effective_schedule_assignment"));
    }

    private MockHttpServletRequestBuilder confirmAppointment(UUID id, long expectedVersion) {
        return auth(post(PATH + "/appointments/{id}/confirm", id), manager).param("expectedVersion", String.valueOf(expectedVersion))
                .param("organizationId", organization.toString()).param("expectedOrganizationVersion", "0")
                .param("scheduleVersionId", schedule.toString()).param("expectedTemplateVersion", "0")
                .param("commandId", UUID.randomUUID().toString());
    }

    private MockHttpServletRequestBuilder hiringBatch(String action, UUID command, UUID first, long firstVersion,
                                                       UUID second, long secondVersion) {
        String format = "{\"id\":\"%s\",\"expectedVersion\":%s}";
        String rows = format.formatted(first, firstVersion) + (second == null ? "" : "," + format.formatted(second, secondVersion));
        return auth(post(PATH + "/hiring/batch"), manager).queryParam("state", "PLANNED")
                .param("action", action).param("commandId", command.toString()).param("rows", "[" + rows + "]");
    }

    @Test
    void firstAppointmentJoinsTheGroupAndKeepsItsOriginalAssignmentIdAcrossRevisions() throws Exception {
        UUID tenant = manager.tenantId();
        UUID group = database.queryForObject("SELECT template_id FROM tna.schedule_version WHERE tenant_id=? AND id=?",
                UUID.class, tenant, schedule);
        database.update("INSERT INTO tna.work_group(tenant_id,id) VALUES(?,?)", tenant, group);
        UUID code=UUID.randomUUID(), daily=UUID.randomUUID();
        int weekday=TODAY.getDayOfWeek().getValue();
        database.update("INSERT INTO tna.work_time_code(tenant_id,id,code) VALUES(?,?,'007')",tenant,code);
        database.update("""
                INSERT INTO tna.work_time_code_version(tenant_id,id,code_id,revision,effective_from,enabled,name,
                    start_time,end_time,reason,created_by) VALUES(?,?,?,1,?,true,'주간','09:00','18:00','기준',?)
                """,tenant,daily,code,TODAY,manager.accountId());
        database.update("INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday,start_time,end_time) VALUES(?,?,?,true,'09:00','18:00')",tenant,schedule,weekday);
        database.update("INSERT INTO tna.work_group_day(tenant_id,schedule_version_id,weekday,code_version_id) VALUES(?,?,?,?)",tenant,schedule,weekday,daily);
        mvc.perform(auth(get(PATH),manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/scheduleDays/0/workCode","007"))
                .andExpect(ReactPageAssertions.data("/onboarding/scheduleDays/0/weekday",weekday));
        var draft = create(TODAY);
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isSeeOther());
        UUID assignment = database.queryForObject("SELECT schedule_assignment_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, tenant, draft);
        assertEquals(group, database.queryForObject("SELECT work_group_id FROM tna.schedule_assignment WHERE tenant_id=? AND id=?",
                UUID.class, tenant, assignment));
        UUID next = UUID.randomUUID();
        database.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES(?,?,?,2,?,?,?)",
                tenant, next, group, TODAY.plusDays(1), "다음날 조 개정", manager.accountId());
        assertEquals(next, database.queryForObject("SELECT schedule_version_id FROM tna.effective_schedule_assignment WHERE tenant_id=? AND id=? AND valid_from=?",
                UUID.class, tenant, assignment, TODAY.plusDays(1)));
        assertEquals(schedule, database.queryForObject("SELECT schedule_version_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, tenant, draft));
        mvc.perform(auth(get(PATH+"/{id}",draft),manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/scheduleDays/0/versionId",schedule.toString()))
                .andExpect(ReactPageAssertions.data("/onboarding/scheduleDays/0/workCode","007"));
    }

    @Test
    void plannedRecordCreatesNothingElseUntilAnIdempotentConfirmation() throws Exception {
        var draft = create(TODAY.plusDays(1));
        assertEquals(1, count("employee"));
        assertEquals(0, count("employee_assignment"));
        assertEquals(0, count("schedule_assignment"));
        UUID command = UUID.randomUUID();
        mvc.perform(confirm(draft, command)).andExpect(status().isSeeOther());
        mvc.perform(confirm(draft, command)).andExpect(status().isSeeOther());
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isConflict());
        assertEquals(2, count("employee"));
        assertEquals(2, count("tenant_account"));
        assertEquals(1, count("employee_assignment"));
        assertEquals(1, count("schedule_assignment"));
        assertEquals(1L, database.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?",
                Long.class, manager.tenantId(), command));
        assertEquals(TODAY.plusDays(1), database.queryForObject("SELECT valid_from FROM tna.schedule_assignment WHERE tenant_id=?",
                LocalDate.class, manager.tenantId()));

        UUID employee = database.queryForObject("SELECT employee_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, manager.tenantId(), draft);
        String number = database.queryForObject("SELECT employee_no FROM tna.employee WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), employee);
        assertEquals(LocalDate.of(1995, 4, 1), database.queryForObject(
                "SELECT birth_date FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?", LocalDate.class, manager.tenantId(), employee));
        assertNotNull(database.queryForObject(
                "SELECT activation_expires_at FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?", java.sql.Timestamp.class, manager.tenantId(), employee));
        assertNull(database.queryForObject("SELECT birth_date FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                LocalDate.class, manager.tenantId(), draft));
        mvc.perform(post("/first-login").with(csrf()).param("companyCode", "ONB-" + manager.tenantId().toString().toUpperCase(Locale.ROOT))
                        .param("employeeNo", number).param("birthDate", "1995-04-01")
                        .param("password", "합성 onboarding early 41!").param("confirmation", "합성 onboarding early 41!"))
                .andExpect(result -> assertNotEquals("/login?activated", result.getResponse().getRedirectedUrl()));
        assertNull(database.queryForObject("SELECT password_hash FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?",
                String.class, manager.tenantId(), employee));
        assertNotNull(database.queryForObject(
                "SELECT activation_expires_at FROM tna.tenant_account WHERE tenant_id=? AND employee_id=?", java.sql.Timestamp.class, manager.tenantId(), employee));
        assertEquals(java.util.List.of("EMPLOYEE"), database.queryForList("""
                SELECT g.role FROM tna.role_grant g JOIN tna.tenant_account a ON a.tenant_id=g.tenant_id AND a.id=g.account_id
                WHERE a.tenant_id=? AND a.employee_id=? AND g.active""", String.class, manager.tenantId(), employee));
        assertEquals(0L, database.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND (before_state::text LIKE '%1995%'
                    OR after_state::text LIKE '%1995%')""", Long.class, manager.tenantId()));
        mvc.perform(auth(get(PATH + "/{id}", draft), manager)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/onboarding/accountStatus", "최초 접속 대기"));
        mvc.perform(auth(post("/admin/employees/{id}/changes", employee), manager)
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "확정일 수정 반례")
                        .param("expectedVersion", "0").param("employeeNo", number).param("displayName", "합성 입사자")
                        .param("joinedOn", TODAY.toString()).param("active", "true"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(auth(post("/admin/employees/bulk"), manager)
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "확정일 일괄 수정 반례")
                        .param("rows", """
                                [{"clientRowId":"%s","id":"%s","expectedVersion":0,"operation":"UPDATE",
                                  "employeeNo":"%s","displayName":"합성 입사자","joinedOn":"%s","active":true}]
                                """.formatted(UUID.randomUUID(), employee, number, TODAY)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void confirmationRequiresBirthDate() throws Exception {
        UUID planned = create(TODAY);
        database.update("UPDATE tna.employee_onboarding SET birth_date=NULL WHERE tenant_id=? AND id=?", manager.tenantId(), planned);
        mvc.perform(confirm(planned, UUID.randomUUID())).andExpect(status().isUnprocessableContent())
                .andExpect(result -> assertTrue(result.getResponse().getContentAsString().contains("생년월일을 입력한 뒤 확정해 주세요.")));
        assertEquals(1, count("employee"));
        assertEquals(1, count("tenant_account"));
        assertEquals("PLANNED", database.queryForObject("SELECT state FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), planned));
    }

    @Test
    void invalidBirthDatesAreRejectedWithoutCreatingARecord() throws Exception {
        LocalDate joined = TODAY.plusDays(3);
        long before = count("employee_onboarding");
        for (String birth : new String[]{null, joined.toString(), "1899-12-31", TODAY.plusDays(1).toString()}) {
            var request = auth(post(PATH), manager).param("displayName", "합성 입사자").param("joinedOn", joined.toString())
                    .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 예정");
            if (birth != null) request.param("birthDate", birth);
            mvc.perform(request).andExpect(status().isUnprocessableContent());
            assertEquals(before, count("employee_onboarding"), "birth=" + birth);
        }
    }

    @Test
    void transitionAndDateAndTenantFailuresPreserveDrafts() throws Exception {
        mvc.perform(draft(post(PATH), TODAY.minusDays(1))).andExpect(status().isUnprocessableContent());
        UUID draft = create(TODAY);
        mvc.perform(draft(post(PATH + "/{id}/changes", draft), TODAY).param("expectedVersion", "0"))
                .andExpect(status().isSeeOther());
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isConflict());
        mvc.perform(auth(post(PATH + "/{id}/withdraw", draft), manager)
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 철회")
                        .param("expectedVersion", "1"))
                .andExpect(status().isSeeOther());
        assertEquals("WITHDRAWN", database.queryForObject("SELECT state FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), draft));
        assertEquals(1, count("employee"));
        assertNull(database.queryForObject("SELECT birth_date FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                LocalDate.class, manager.tenantId(), draft));
        mvc.perform(auth(get(PATH + "/{id}", draft), member(UUID.randomUUID(), "ATTENDANCE_ADMIN")))
                .andExpect(status().isNotFound());
        mvc.perform(auth(get(PATH), member(UUID.randomUUID(), "COMPANY_REPRESENTATIVE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void failureAfterWritingEmployeeAndOrganizationRollsBackTheCommand() throws Exception {
        UUID draft = create(TODAY);
        UUID command = UUID.randomUUID();
        doThrow(new DataIntegrityViolationException("합성 근무 배정 실패")).when(schedules)
                .insertAssignment(eq(manager.tenantId()), any(), any(), eq(schedule), eq(TODAY), any(), any());
        mvc.perform(confirm(draft, command)).andExpect(status().isConflict());
        assertEquals(1, count("employee"));
        assertEquals(0, count("employee_assignment"));
        assertEquals(0, count("schedule_assignment"));
        assertEquals("PLANNED", database.queryForObject("SELECT state FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), draft));
        assertEquals(0L, database.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?",
                Long.class, manager.tenantId(), command));
    }

    @Test
    void failureAfterPersonnelAndAccountWritesRollsBackThem() throws Exception {
        UUID draft = create(TODAY);
        doThrow(new DataIntegrityViolationException("합성 확정 갱신 실패")).when(onboardingMapper)
                .confirm(any(), any(), anyLong(), any(), any(), any(), any(), anyLong(), any(), any(), any());
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isConflict());
        assertEquals(1, count("employee"));
        assertEquals(1, count("tenant_account"));
        assertEquals(0, count("employee_personnel"));
        assertEquals(0, count("employee_assignment"));
        assertEquals("PLANNED", database.queryForObject("SELECT state FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), draft));
    }

    @Test
    void firstDayUsesFirstLoginAndShowsTheInitialAppointmentBeforeClockIn() throws Exception {
        UUID draft = create(TODAY);
        mvc.perform(confirm(draft, UUID.randomUUID())).andExpect(status().isSeeOther());
        UUID employee = database.queryForObject("SELECT employee_id FROM tna.employee_onboarding WHERE tenant_id=? AND id=?",
                UUID.class, manager.tenantId(), draft);
        String employeeNo = database.queryForObject("SELECT employee_no FROM tna.employee WHERE tenant_id=? AND id=?",
                String.class, manager.tenantId(), employee);
        database.update("""
                INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday,start_time,end_time)
                VALUES(?,?,?,true,TIME '09:00',TIME '18:00')
                """, manager.tenantId(), schedule, TODAY.getDayOfWeek().getValue());
        String companyCode = "ONB-" + manager.tenantId().toString().toUpperCase(Locale.ROOT);
        String password = "합성 onboarding acceptance 41!";
        mvc.perform(post("/first-login").with(csrf()).param("companyCode", companyCode).param("employeeNo", employeeNo)
                        .param("birthDate", "1995-04-01").param("password", password).param("confirmation", password))
                .andExpect(redirectedUrl("/login?activated"));
        var session = (MockHttpSession) mvc.perform(post("/login").with(csrf())
                        .param("companyCode", companyCode).param("email", employeeNo).param("password", password))
                .andExpect(redirectedUrl("/me/home")).andReturn().getRequest().getSession(false);

        mvc.perform(get("/me/profile").session(session)).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/profile/employeeNo", employeeNo))
                .andExpect(ReactPageAssertions.data("/personalDetails/appointments/0/organizationName", "합성 조직"))
                .andExpect(ReactPageAssertions.data("/personalDetails/appointments/0/initial", true))
                .andExpect(result -> {
                    var appointment = ReactPageAssertions.envelope(result).at("/data/personalDetails/appointments/0");
                    assertTrue(appointment.path("reason").isMissingNode());
                    assertTrue(appointment.path("decidedBy").isMissingNode());
                });
        mvc.perform(get("/me/schedule").session(session).param("date", TODAY.toString())).andExpect(status().isOk())
                .andExpect(ReactPageAssertions.data("/selectedDay/scheduleVersionId", schedule.toString()));
        mvc.perform(auth(post("/admin/networks/changes"), manager).param("network", "127.0.0.1/32")
                        .param("label", "합성 허용망").param("_wideConfirmed", "on").param("reason", "첫날 출근 검증")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther());
        mvc.perform(post("/me/attendance/events").session(session).with(csrf()).with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    return request;
                }).param("eventKind", "IN").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/me/attendance"));
        assertEquals(1L, database.queryForObject("SELECT count(*) FROM tna.attendance_event WHERE tenant_id=? AND employee_id=?",
                Long.class, manager.tenantId(), employee));
    }

    private UUID create(LocalDate joinedOn) throws Exception {
        String location = mvc.perform(draft(post(PATH), joinedOn)).andExpect(status().isSeeOther())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
    }

    private MockHttpServletRequestBuilder draft(MockHttpServletRequestBuilder request, LocalDate joinedOn) {
        return auth(request, manager).param("displayName", "합성 입사자").param("joinedOn", joinedOn.toString())
                .param("birthDate", "1995-04-01")
                .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 예정");
    }

    private MockHttpServletRequestBuilder confirm(UUID id, UUID command) {
        return auth(post(PATH + "/{id}/confirm", id), manager).param("expectedVersion", "0")
                .param("organizationId", organization.toString()).param("expectedOrganizationVersion", "0")
                .param("scheduleVersionId", schedule.toString()).param("expectedTemplateVersion", "0")
                .param("commandId", command.toString()).param("reason", "합성 확정");
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, TnaPrincipal actor) {
        var authorities = actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        return request.with(authentication(new UsernamePasswordAuthenticationToken(actor, null, authorities))).with(csrf());
    }

    private long count(String table) {
        return database.queryForObject("SELECT count(*) FROM tna." + table + " WHERE tenant_id=?", Long.class, manager.tenantId());
    }

    private TnaPrincipal member(UUID tenant, String role) {
        UUID employee = UUID.randomUUID(), account = UUID.randomUUID();
        database.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES(?,?,?)", tenant,
                "ONB-" + tenant.toString().toUpperCase(Locale.ROOT), "합성 입사 검증");
        database.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES(?,?,?,?,?)",
                tenant, employee, "ADMIN", "합성 담당자", TODAY.minusYears(1));
        database.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES(?,?,?,?,?)",
                tenant, account, employee, account + "@example.test", "synthetic-onboarding-hash");
        for (String grant : Set.of("EMPLOYEE", role)) {
            database.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES(?,?,?)", tenant, account, grant);
        }
        return new TnaPrincipal(tenant, account, employee, 1, Set.of("EMPLOYEE", role), Instant.now());
    }
}
