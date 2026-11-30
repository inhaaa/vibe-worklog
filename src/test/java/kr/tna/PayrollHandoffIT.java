package kr.tna;

import static kr.tna.MonthCloseExportIT.as;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.common.tenant.TenantTransactions;
import kr.tna.common.web.ReactPageViewResolver;
import kr.tna.request.LeaveAttributionData.Form;
import kr.tna.request.LeaveAttributionService;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.request.RequestData.BucketForm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.w3c.dom.Element;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class PayrollHandoffIT {
    private static final String ADMIN = "/admin/payroll/handoffs";
    private static final String INBOX = "/payroll/handoffs";
    private static final String CLOSE = "/admin/attendance/month-close";
    private static final String EXIT = "/admin/leave-balances/employment";
    private static final String PAGE = ReactPageViewResolver.MEDIA_TYPE;
    private static final String MONTH = "2024-03";
    private static final LocalDate FIRST = LocalDate.of(2024, 3, 1);
    private static final LocalDate LAST = FIRST.plusDays(1);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String EMPLOYEE_NO = "PAY-101";
    private static final String SOURCE_REFERENCE = "급여 전달 금지 합성 원장 근거";
    private static final String EXIT_REASON = "급여 전달 금지 합성 확정 사유";
    private static final String ACK = "PAYROLL_HANDOFF_ACK";
    private static final String EXPORT = "PAYROLL_HANDOFF_EXPORT";
    private static final String PASSWORD = "Synthetic payroll password 56!";
    private static final String HASH = PasswordPolicy.passwordEncoder().encode(PASSWORD);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mvc;
    @Autowired ClockService clocks;
    @Autowired TenantTransactions tenantTransactions;
    @Autowired LeaveWorkflowService leave;
    @Autowired LeaveAttributionService attribution;
    @MockitoSpyBean BusinessCommands businessCommands;
    private JdbcTemplate db;
    private TnaPrincipal publisher;
    private UUID worker;
    private String companyCode;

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
    void closedMonthWithAnExitReceipt() throws Exception {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        UUID tenant = company();
        companyCode = companyCode(tenant);
        publisher = account(tenant, "근태 발행자", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
        worker = employee(tenant, EMPLOYEE_NO, "=합성 퇴사 사원", FIRST, LAST);
        seedWorkday();
        mvc.perform(post("/admin/calculations").with(as(publisher)).with(csrf())
                .param("employeeId", worker.toString()).param("from", FIRST.toString()).param("to", LAST.toString())
                .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 근태 산정"))
                .andExpect(status().isSeeOther());
        close("CLOSE", 0);

        UUID bucket = leave.openBucket(publisher, new BucketForm(worker, FIRST, FIRST, null, new BigDecimal("1.5"),
                SOURCE_REFERENCE, "합성 기초 이관", UUID.randomUUID()));
        attribution.save(publisher, bucket, new Form(0L, "CONFIRMED", FIRST.getYear(), true, SOURCE_REFERENCE,
                "합성 귀속 확인", UUID.randomUUID()));
        var exit = ReactPageAssertions.envelope(mvc.perform(get(EXIT).param("employeeId", worker.toString())
                .accept(PAGE).with(as(publisher))).andExpect(status().isOk()).andReturn()).required("data").required("exit");
        assertTrue(exit.required("canPost").asBoolean(), exit.toString());
        mvc.perform(command(EXIT + "/settle", Map.of("employeeId", worker, "token", exit.required("token").asString(),
                "reason", EXIT_REASON, "commandId", UUID.randomUUID(), "priorHistoryConfirmed", false)).with(as(publisher)))
                .andExpect(status().isOk());
    }

    @Test
    void payrollReadAccessDisappearsFromAnOldSessionAndAfterReloginOnRevocation() throws Exception {
        String id = publish(1).required("id").asString();
        UUID tenant = publisher.tenantId();
        var reviewer = payrollAccount(tenant, "급여 수신자");
        var other = payrollAccount(company(), "타사 급여 담당");
        for (var roles : List.of(Set.of("EMPLOYEE"), Set.of("EMPLOYEE", "APPROVER"),
                Set.of("EMPLOYEE", "COMPANY_REPRESENTATIVE"))) {
            var unrelated = account(tenant, "급여 외 역할", roles);
            mvc.perform(page(INBOX + "/" + id).with(as(unrelated))).andExpect(status().isForbidden());
        }
        mvc.perform(page(INBOX + "/" + id).with(as(other))).andExpect(status().isNotFound());
        mvc.perform(get(INBOX + "/" + id + "/export").with(as(other))).andExpect(status().isNotFound());
        acknowledge(other, id, 1, UUID.randomUUID()).andExpect(status().isNotFound());
        mvc.perform(page(ADMIN).param("month", MONTH).with(as(reviewer))).andExpect(status().isForbidden());
        mvc.perform(page(EXIT).param("employeeId", worker.toString()).with(as(reviewer))).andExpect(status().isForbidden());
        mvc.perform(get(CLOSE + "/export").param("month", MONTH).param("version", "1").param("scope", "COMPANY")
                .with(as(reviewer))).andExpect(status().isForbidden());

        MockHttpSession oldSession = login(reviewer);
        detail(mvc.perform(page(INBOX + "/" + id).session(oldSession))).required("handoff");
        revokePayrollRole(reviewer);
        mvc.perform(page(INBOX + "/" + id).session(oldSession)).andExpect(status().isUnauthorized());
        assertTrue(oldSession.isInvalid());
        MockHttpSession relogin = login(reviewer);
        mvc.perform(page(INBOX).session(relogin)).andExpect(status().isForbidden());
        mvc.perform(command(INBOX + "/" + id + "/ack", Map.of("expectedRevision", 1, "commandId", UUID.randomUUID()))
                .session(relogin)).andExpect(status().isForbidden());
    }

    @Test
    void reopeningHidesTheOldPayloadRejectsReplaysAndLeavesTheReceiptInHistory() throws Exception {
        Map<String, Object> originalPublish = publishBody(1);
        var original = body(mvc.perform(command(ADMIN, originalPublish).with(as(publisher))));
        String first = original.required("id").asString();
        assertEquals(original, body(mvc.perform(command(ADMIN, originalPublish).with(as(publisher)))));
        var originalRecipient = payrollAccount(publisher.tenantId(), "첫 수신자");
        var nextRecipient = payrollAccount(publisher.tenantId(), "재마감 수신자");
        UUID commandId = UUID.randomUUID();
        var receipt = body(acknowledge(originalRecipient, first, 1, commandId));
        db.update("UPDATE tna.employee SET display_name='변경된 수신자 이름' WHERE tenant_id=? AND id=?",
                publisher.tenantId(), originalRecipient.employeeId());
        assertEquals(receipt, body(acknowledge(originalRecipient, first, 1, commandId)));
        UUID lookedUpCommand = UUID.randomUUID();
        assertEquals(receipt, body(acknowledge(nextRecipient, first, 1, lookedUpCommand)));
        assertEquals(receipt, body(acknowledge(nextRecipient, first, 1, lookedUpCommand)));

        close("REOPEN", 1);
        var openPreview = ReactPageAssertions.envelope(mvc.perform(page(ADMIN).param("month", MONTH).with(as(publisher)))
                .andExpect(status().isOk()).andReturn()).at("/data/payrollPreview");
        assertTrue(openPreview.path("closureVersion").isNull() || openPreview.path("closureVersion").isMissingNode());
        assertTrue(openPreview.path("closedAt").isNull() || openPreview.path("closedAt").isMissingNode());
        assertEquals("MONTH_NOT_CLOSED", openPreview.at("/blockers/0/code").asString());
        var reopen = JSON.readTree(db.queryForObject("""
                SELECT before_state::text FROM tna.org_audit_event WHERE tenant_id=? AND action='ATTENDANCE_MONTH_REOPEN'
                """, String.class, publisher.tenantId()));
        assertEquals(first, reopen.required("handoffId").asString());
        assertEquals(1, reopen.required("handoffRevision").asInt());
        assertEquals(original.required("closureId"), reopen.required("closureId"));
        assertHistoryOnly(originalRecipient, first, receipt, "STALE");
        acknowledge(originalRecipient, first, 1, commandId).andExpect(status().isConflict());
        acknowledge(nextRecipient, first, 1, UUID.randomUUID()).andExpect(status().isConflict());
        mvc.perform(command(ADMIN, originalPublish).with(as(publisher))).andExpect(status().isConflict());

        close("CLOSE", 2);
        var second = publish(3);
        assertEquals(2, second.required("revision").asInt());
        assertEquals(3, second.required("closureVersion").asInt());
        String current = second.required("id").asString();
        assertNotEquals(first, current);
        assertHistoryOnly(originalRecipient, first, receipt, "SUPERSEDED");
        assertEquals("WAITING", detail(mvc.perform(page(INBOX + "/" + current).with(as(nextRecipient))))
                .at("/handoff/status").asString());
        acknowledge(nextRecipient, current, 2, lookedUpCommand).andExpect(status().isConflict());
        var nextReceipt = body(acknowledge(nextRecipient, current, 2, UUID.randomUUID()));
        assertEquals(nextRecipient.accountId().toString(), nextReceipt.required("receivedBy").asString());
        assertEquals(2, nextReceipt.required("revision").asInt());
        assertHistoryOnly(originalRecipient, first, receipt, "SUPERSEDED");
    }

    @Test
    void concurrentAcknowledgmentsReturnTheSameReceiptAndWriteOneAcknowledgmentAndAudit() throws Exception {
        String id = publish(1).required("id").asString();
        var first = payrollAccount(publisher.tenantId(), "급여 수신 A");
        var second = payrollAccount(publisher.tenantId(), "급여 수신 B");
        UUID firstCommand = UUID.randomUUID(), nextCommand = UUID.randomUUID();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = threads.submit(() -> awaitAndAcknowledge(first, id, firstCommand, ready, start));
            var b = threads.submit(() -> awaitAndAcknowledge(second, id, nextCommand, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var receipt = a.get(30, TimeUnit.SECONDS);
            assertEquals(receipt, b.get(30, TimeUnit.SECONDS));
            assertTrue(Set.of(first.accountId().toString(), second.accountId().toString())
                    .contains(receipt.required("receivedBy").asString()));
            assertEquals(1, receipt.required("revision").asInt());
        }
        assertEquals(1L, db.queryForObject("SELECT count(*) FROM tna.payroll_handoff_ack WHERE tenant_id=? AND handoff_id=?",
                Long.class, publisher.tenantId(), UUID.fromString(id)));
        assertEquals(1L, db.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND command_id IN (?,?)
                AND action='PAYROLL_HANDOFF_ACK' AND target_kind='PAYROLL_HANDOFF' AND target_id=?
                """, Long.class, publisher.tenantId(), firstCommand, nextCommand, UUID.fromString(id)));
    }

    @Test
    void exportDoesNotReturnTheEncodedFileWhenRevocationCommitsBeforeTheFinalCheck() throws Exception {
        String id = publish(1).required("id").asString();
        var reviewer = payrollAccount(publisher.tenantId(), "다운로드 중 권한 회수");
        MockHttpSession session = login(reviewer);

        var download = whileCommandPaused(reviewer, EXPORT, PauseAt.BEFORE_CHECK,
                () -> mvc.perform(get(INBOX + "/" + id + "/export").session(session)),
                () -> { revokePayrollRole(reviewer); return null; });

        download.andExpect(status().isForbidden()).andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(content().contentTypeCompatibleWith("application/json")).andExpect(jsonPath("$.message").isNotEmpty());
        assertEquals(0L, auditCount(EXPORT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void exportDoesNotReturnTheEncodedFileAfterReopenOrReplacement(boolean publishReplacement) throws Exception {
        String id = publish(1).required("id").asString();
        var reviewer = payrollAccount(publisher.tenantId(), "다운로드 중 마감 재개");

        var download = whileCommandPaused(reviewer, EXPORT, PauseAt.BEFORE_CHECK,
                () -> mvc.perform(get(INBOX + "/" + id + "/export").with(as(reviewer))),
                () -> {
                    close("REOPEN", 1);
                    if (publishReplacement) {
                        close("CLOSE", 2);
                        var replacement = publish(3);
                        assertEquals(2, replacement.required("revision").asInt());
                        assertNotEquals(id, replacement.required("id").asString());
                    }
                    return null;
                });

        download.andExpect(status().isConflict()).andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(content().contentTypeCompatibleWith("application/json")).andExpect(jsonPath("$.message").isNotEmpty());
        assertEquals(0L, auditCount(EXPORT));
    }

    @Test
    void acknowledgeDoesNotPersistWhenReopenCommitsBeforeTheLockedCheck() throws Exception {
        String id = publish(1).required("id").asString();
        var reviewer = payrollAccount(publisher.tenantId(), "마감 재개와 수신 경쟁");

        var response = whileCommandPaused(reviewer, ACK, PauseAt.BEFORE_CHECK,
                () -> acknowledge(reviewer, id, 1, UUID.randomUUID()),
                () -> { close("REOPEN", 1); return null; });

        response.andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty());
        assertEquals(0L, acknowledgmentCount(id));
        assertEquals(0L, auditCount(ACK));
    }

    @Test
    void reopenPreservesAnAcknowledgmentCommittedBeforeTheResponseRecheck() throws Exception {
        String id = publish(1).required("id").asString();
        var reviewer = payrollAccount(publisher.tenantId(), "재개보다 먼저 완료한 수신자");

        var response = whileCommandPaused(reviewer, ACK, PauseAt.AFTER_COMMIT,
                () -> acknowledge(reviewer, id, 1, UUID.randomUUID()), () -> {
                    assertEquals(1L, acknowledgmentCount(id));
                    assertEquals(1L, auditCount(ACK));
                    close("REOPEN", 1);
                    return null;
                });

        response.andExpect(status().isConflict());
        assertEquals(1L, acknowledgmentCount(id));
        assertEquals(1L, auditCount(ACK));
        var previous = detail(mvc.perform(page(INBOX + "/" + id).with(as(reviewer))));
        assertEquals("STALE", previous.at("/handoff/status").asString());
        assertEquals(reviewer.accountId().toString(), previous.at("/handoff/receipt/receivedBy").asString());
        assertEquals(1, previous.at("/handoff/receipt/revision").asInt());
    }

    private enum PauseAt { BEFORE_CHECK, AFTER_COMMIT }

    private ResultActions whileCommandPaused(TnaPrincipal actor, String action, PauseAt point,
            Callable<ResultActions> request, Callable<Void> competingRequest) throws Exception {
        var paused = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        // The spreadsheet is already encoded at EXPORT entry. Only pause the call; its authorization and SQL still run.
        doAnswer(invocation -> {
            Object result = point == PauseAt.AFTER_COMMIT ? invocation.callRealMethod() : null;
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "잠금 경합을 만들기 전에 트랜잭션이 끝나야 합니다.");
            paused.countDown();
            assertTrue(proceed.await(30, TimeUnit.SECONDS), "경쟁하는 요청의 완료 신호가 없습니다.");
            return point == PauseAt.BEFORE_CHECK ? invocation.callRealMethod() : result;
        }).when(businessCommands).executeChecked(argThat(principal -> principal != null
                        && actor.tenantId().equals(principal.tenantId()) && actor.accountId().equals(principal.accountId())),
                any(UUID.class), eq(action), eq("PAYROLL_HANDOFF"), anyString(), anyString(), eq("PAYROLL_REVIEWER"),
                any(), any(), any());

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var original = threads.submit(request);
            try {
                try {
                    assertTrue(paused.await(10, TimeUnit.SECONDS), "급여 명령이 검증 지점에 도달하지 않았습니다.");
                    var competitor = threads.submit(competingRequest);
                    try {
                        competitor.get(20, TimeUnit.SECONDS);
                    } finally {
                        competitor.cancel(true);
                    }
                } finally {
                    proceed.countDown();
                }
                return original.get(20, TimeUnit.SECONDS);
            } finally {
                original.cancel(true);
            }
        }
    }

    private long acknowledgmentCount(String id) {
        return db.queryForObject("SELECT count(*) FROM tna.payroll_handoff_ack WHERE tenant_id=? AND handoff_id=?",
                Long.class, publisher.tenantId(), UUID.fromString(id));
    }

    private long auditCount(String action) {
        return db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND action=?",
                Long.class, publisher.tenantId(), action);
    }

    private void revokePayrollRole(TnaPrincipal reviewer) throws Exception {
        mvc.perform(command("/admin/access/roles/PAYROLL_REVIEWER/members/bulk", Map.of(
                "commandId", UUID.randomUUID(), "reason", "합성 급여 권한 회수", "rows", List.of(Map.of(
                        "clientRowId", UUID.randomUUID(), "employeeId", reviewer.employeeId(), "expectedVersion", 0,
                        "operation", "REVOKE")))).with(as(publisher))).andExpect(status().isOk());
    }

    @Test
    void reviewerReconcilesOnlyTheFrozenInputQuantitiesAndDownloadsThreeSafeSheets() throws Exception {
        String id = publish(1).required("id").asString();
        var reviewer = payrollAccount(publisher.tenantId(), "급여 조회 담당");
        var detail = detail(mvc.perform(page(INBOX + "/" + id).with(as(reviewer))));
        assertEquals("WAITING", detail.at("/handoff/status").asString());
        assertTrue(detail.required("canAcknowledge").asBoolean());
        assertEquals(1, detail.required("attendance").size());
        assertEquals(1, detail.required("exits").size());
        var work = detail.at("/attendance/0");
        var exit = detail.at("/exits/0");
        assertEquals(worker.toString(), work.required("employeeId").asString());
        assertEquals(work.required("employeeId"), exit.required("employeeId"));
        assertEquals(EMPLOYEE_NO, work.required("employeeNo").asString());
        assertEquals(work.required("employeeNo"), exit.required("employeeNo"));
        assertEquals(28_800_000L, work.required("actualMillis").asLong());
        assertEquals(0.0, work.required("leaveDays").asDouble());
        assertEquals(LAST.toString(), exit.required("leftOn").asString());
        assertEquals(1.5, exit.required("settlementDays").asDouble());
        assertEquals(1.5, exit.at("/buckets/0/openingDays").asDouble());
        assertTrue(exit.path("reason").isMissingNode());
        assertTrue(exit.at("/buckets/0/sourceReference").isMissingNode());
        noPrivateEvidence(detail.toString());

        var response = mvc.perform(get(INBOX + "/" + id + "/export").with(as(reviewer))).andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andReturn().getResponse();
        assertTrue(response.getHeader("Cache-Control").contains("private"));
        assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        assertTrue(response.getHeader("Content-Disposition").contains(MONTH));
        assertEquals("WAITING", detail(mvc.perform(page(INBOX + "/" + id).with(as(reviewer))))
                .at("/handoff/status").asString());
        var rowsBySheet = worksheets(response.getContentAsByteArray());
        assertEquals(3, rowsBySheet.size());
        assertEquals(8.0, Double.parseDouble(numberFor(rowsBySheet.get(1), "실근로시간")));
        assertEquals(0.0, Double.parseDouble(numberFor(rowsBySheet.get(1), "사용휴가")));
        assertEquals(1.5, Double.parseDouble(numberFor(rowsBySheet.get(2), "정산일수")));
        assertTrue(rowsBySheet.get(1).stream().flatMap(List::stream)
                .anyMatch(cell -> "inlineStr".equals(cell.type()) && "=합성 퇴사 사원".equals(cell.value())));
        assertEquals(1L, db.queryForObject("""
                SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND target_id=? AND actor_account_id=?
                AND action='PAYROLL_HANDOFF_EXPORT' AND target_kind='PAYROLL_HANDOFF'
                """, Long.class, publisher.tenantId(), UUID.fromString(id), reviewer.accountId()));
        db.update("UPDATE tna.employee SET display_name='변경된 발행자 이름' WHERE tenant_id=? AND id=?",
                publisher.tenantId(), publisher.employeeId());
        assertArrayEquals(response.getContentAsByteArray(), mvc.perform(get(INBOX + "/" + id + "/export").with(as(reviewer)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    @Test
    void failedAuditRollsBackAcknowledgmentAndPublisherCannotAcknowledge() throws Exception {
        UUID tenant = publisher.tenantId();
        String id = publish(1).required("id").asString();
        db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,'PAYROLL_REVIEWER')", tenant, publisher.accountId());
        var dualRolePublisher = new TnaPrincipal(tenant, publisher.accountId(), publisher.employeeId(), 1,
                Set.of("EMPLOYEE", "ATTENDANCE_ADMIN", "PAYROLL_REVIEWER"), Instant.now());
        acknowledge(dualRolePublisher, id, 1, UUID.randomUUID()).andExpect(status().isForbidden());

        var reviewer = payrollAccount(tenant, "급여 수신 담당");
        UUID commandId = UUID.randomUUID();
        String trigger = "payroll_audit_" + commandId.toString().replace("-", "");
        db.execute("CREATE FUNCTION tna." + trigger + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.command_id='" + commandId + "'::uuid THEN RAISE EXCEPTION 'Synthetic payroll audit failure'; "
                + "END IF; RETURN NEW; END $$");
        try {
            db.execute("CREATE TRIGGER " + trigger + " BEFORE INSERT ON tna.org_audit_event FOR EACH ROW EXECUTE FUNCTION tna." + trigger + "()");
            acknowledge(reviewer, id, 1, commandId).andExpect(status().isServiceUnavailable());
            assertEquals(0L, db.queryForObject("SELECT count(*) FROM tna.payroll_handoff_ack WHERE tenant_id=? AND handoff_id=?",
                    Long.class, tenant, UUID.fromString(id)));
            assertEquals("WAITING", detail(mvc.perform(page(INBOX + "/" + id).with(as(reviewer))))
                    .at("/handoff/status").asString());
        } finally {
            db.execute("DROP TRIGGER IF EXISTS " + trigger + " ON tna.org_audit_event");
            db.execute("DROP FUNCTION tna." + trigger + "()");
        }
        assertEquals(reviewer.accountId().toString(), body(acknowledge(reviewer, id, 1, commandId)).required("receivedBy").asString());
    }

    private static void noPrivateEvidence(String text) {
        for (String value : List.of(SOURCE_REFERENCE, EXIT_REASON, "127.0.0.1", "@example.test")) {
            assertFalse(text.contains(value), value);
        }
    }

    private record Cell(String type, String value) { }

    private static List<List<List<Cell>>> worksheets(byte[] book) throws Exception {
        var sheets = new ArrayList<List<List<Cell>>>();
        var documents = DocumentBuilderFactory.newInstance();
        documents.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (var zip = new ZipInputStream(new ByteArrayInputStream(book))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().matches("xl/worksheets/sheet[0-9]+\\.xml")) continue;
                byte[] xml = zip.readAllBytes();
                noPrivateEvidence(new String(xml, StandardCharsets.UTF_8));
                var document = documents.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
                assertEquals(0, document.getElementsByTagName("f").getLength());
                var rows = document.getElementsByTagName("row");
                var sheet = new ArrayList<List<Cell>>();
                for (int i = 0; i < rows.getLength(); i++) {
                    var columns = ((Element) rows.item(i)).getElementsByTagName("c");
                    var row = new ArrayList<Cell>();
                    for (int j = 0; j < columns.getLength(); j++) {
                        var cell = (Element) columns.item(j);
                        row.add(new Cell(cell.getAttribute("t"), cell.getTextContent()));
                    }
                    sheet.add(row);
                }
                sheets.add(sheet);
            }
        }
        return sheets;
    }

    private static String numberFor(List<List<Cell>> sheet, String heading) {
        int column = -1;
        for (var row : sheet) {
            for (int index = 0; index < row.size(); index++) {
                if (row.get(index).value().replace(" ", "").startsWith(heading)) column = index;
            }
            if (column >= 0 && row.stream().anyMatch(cell -> EMPLOYEE_NO.equals(cell.value()))) {
                var amount = row.get(column);
                assertEquals("n", amount.type(), heading);
                return amount.value();
            }
        }
        throw new AssertionError("Missing payroll quantity: " + heading + " " + sheet);
    }

    private JsonNode awaitAndAcknowledge(TnaPrincipal actor, String id, UUID commandId, CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        return body(acknowledge(actor, id, 1, commandId));
    }

    private void assertHistoryOnly(TnaPrincipal reviewer, String id, JsonNode receipt, String expectedStatus) throws Exception {
        var previous = detail(mvc.perform(page(INBOX + "/" + id).with(as(reviewer))));
        assertEquals(expectedStatus, previous.at("/handoff/status").asString());
        assertEquals(receipt, previous.at("/handoff/receipt"));
        assertFalse(previous.required("canAcknowledge").asBoolean());
        assertTrue(previous.path("attendance").isEmpty());
        assertTrue(previous.path("exits").isEmpty());
        mvc.perform(get(INBOX + "/" + id + "/export").with(as(reviewer))).andExpect(status().isConflict());
    }

    private JsonNode publish(int closureVersion) throws Exception {
        return body(mvc.perform(command(ADMIN, publishBody(closureVersion)).with(as(publisher))));
    }

    private Map<String, Object> publishBody(int closureVersion) throws Exception {
        var preview = ReactPageAssertions.envelope(mvc.perform(page(ADMIN).param("month", MONTH).with(as(publisher)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value("payroll/admin-handoffs")).andReturn())
                .at("/data/payrollPreview");
        assertEquals(closureVersion, preview.required("closureVersion").asInt());
        assertEquals(1, preview.required("exitExpected").asInt());
        assertEquals(1, preview.required("exitReady").asInt());
        assertTrue(preview.required("blockers").isEmpty(), preview.toString());
        return Map.of("month", MONTH, "closureVersion", closureVersion, "previewToken", preview.required("previewToken").asString(),
                "commandId", UUID.randomUUID());
    }

    private JsonNode detail(ResultActions response) throws Exception {
        return ReactPageAssertions.envelope(response.andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value("payroll/handoff-detail")).andReturn()).at("/data/payrollDetail");
    }

    private ResultActions acknowledge(TnaPrincipal actor, String id, int revision, UUID commandId) throws Exception {
        return mvc.perform(command(INBOX + "/" + id + "/ack", Map.of("expectedRevision", revision, "commandId", commandId)).with(as(actor)));
    }

    private static JsonNode body(ResultActions response) throws Exception {
        return JSON.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private static MockHttpServletRequestBuilder page(String path) {
        return get(path).accept(PAGE);
    }

    private static MockHttpServletRequestBuilder command(String path, Map<String, Object> form) {
        return post(path).with(csrf()).contentType("application/json").accept("application/json").content(JSON.writeValueAsString(form));
    }

    private void close(String action, long version) throws Exception {
        mvc.perform(command(CLOSE, Map.of("month", MONTH, "action", action, "expectedVersion", version,
                "commandId", UUID.randomUUID(), "reason", "합성 월 마감과 재개")).with(as(publisher))).andExpect(status().isOk());
    }

    private MockHttpSession login(TnaPrincipal account) throws Exception {
        var session = (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("companyCode", companyCode)
                .param("email", account.accountId() + "@example.test").param("password", PASSWORD))
                .andExpect(redirectedUrl("/me/home")).andReturn().getRequest().getSession(false);
        assertNotNull(session);
        return session;
    }

    private UUID company() {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 급여 회사')",
                id, companyCode(id));
        return id;
    }

    private static String companyCode(UUID tenant) {
        return "PAY-" + tenant.toString().toUpperCase(java.util.Locale.ROOT);
    }

    private TnaPrincipal payrollAccount(UUID tenant, String name) {
        return account(tenant, name, Set.of("EMPLOYEE", "PAYROLL_REVIEWER"));
    }

    private TnaPrincipal account(UUID tenant, String name, Set<String> roles) {
        UUID id = UUID.randomUUID();
        UUID staff = employee(tenant, id.toString(), name, FIRST.plusMonths(1), null);
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, id, staff, id + "@example.test", HASH);
        for (String role : roles) {
            db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, id, role);
        }
        return new TnaPrincipal(tenant, id, staff, 1, roles, Instant.now());
    }

    private UUID employee(UUID tenant, String number, String name, LocalDate joined, LocalDate left) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,left_on) VALUES (?,?,?,?,?,?)",
                tenant, id, number, name, joined, left);
        return id;
    }

    private void seedWorkday() {
        UUID tenant = publisher.tenantId(), author = publisher.accountId();
        UUID template = UUID.randomUUID(), version = UUID.randomUUID(), network = UUID.randomUUID();
        int weekday = FIRST.getDayOfWeek().getValue();
        db.update("INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,'ONE','합성 일정',?,?)",
                tenant, template, author, author);
        db.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES (?,?,?,1,?,'합성 일정',?)",
                tenant, version, template, FIRST, author);
        db.update("INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday) SELECT ?,?,n,false FROM generate_series(1,7) n",
                tenant, version);
        db.update("UPDATE tna.schedule_day SET workday=true,start_time=TIME '09:00',end_time=TIME '18:00' WHERE tenant_id=? AND version_id=? AND weekday=?",
                tenant, version, weekday);
        db.update("INSERT INTO tna.schedule_break(tenant_id,version_id,weekday,sequence,start_time,end_time) VALUES (?,?,?,1,TIME '12:00',TIME '13:00')",
                tenant, version, weekday);
        db.update("INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,valid_from,reason,created_by,updated_by) VALUES (?,gen_random_uuid(),?,?,?,'합성 배정',?,?)",
                tenant, worker, version, FIRST, author, author);
        CalendarSeed.period(db, publisher, FIRST, LAST, "합성 달력", LAST + "|NON_WORKDAY|휴무|합성 휴무");
        db.update("INSERT INTO tna.allowed_network(tenant_id,id,label,network,valid_from,reason,created_by) VALUES (?,?,'합성 사무실','127.0.0.1/32'::cidr,?,'합성 출퇴근',?)",
                tenant, network, Timestamp.from(FIRST.atStartOfDay(SEOUL).toInstant()), author);
        for (var punch : Map.of("IN", 9, "OUT", 18).entrySet()) {
            var at = Timestamp.from(FIRST.atTime(punch.getValue(), 0).atZone(SEOUL).toInstant());
            db.update("""
                    INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,
                        client_command_id,source,validated_ip,network_id,assigned_work_date)
                    VALUES (?,gen_random_uuid(),?,?,?,?,gen_random_uuid(),'IP','127.0.0.1'::inet,?,?)
                    """, tenant, worker, punch.getKey(), at, at, network, FIRST);
        }
        db.update("INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision) VALUES (?,?,?,2,0)",
                tenant, worker, FIRST);
        assertTrue(tenantTransactions.execute(tenant, () -> clocks.autoConfirm(tenant, worker, FIRST, null)));
    }
}
