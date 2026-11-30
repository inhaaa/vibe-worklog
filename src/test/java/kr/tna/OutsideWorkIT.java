package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.AccountData.ApproverForm;
import kr.tna.org.ApproverService;
import kr.tna.org.OrgException;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.request.RequestData.*;
import kr.tna.worktime.MonthEndReviewQueries;
import kr.tna.worktime.WorktimeService;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/** 사외 근무 신청·결재·취소, 허용망 밖 출퇴근, 출장일 재계산(설계 2026-11-27-outside-work-design.md §2·§3·§4·§7). */
@SpringBootTest
@AutoConfigureMockMvc
class OutsideWorkIT {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PAGE = "application/vnd.worklog.page+json";
    private static final String OFFICE = "127.0.0.1", OUTSIDE = "198.51.100.7";

    @Autowired MockMvc mvc;
    @Autowired LeaveWorkflowService flow;
    @Autowired ClockService clocks;
    @Autowired WorktimeService worktime;
    @Autowired ApproverService approvers;
    @Autowired Clock clock;
    @Autowired MonthEndReviewQueries monthEnd;
    private JdbcTemplate db;
    private UUID tenant;
    private LocalDate today;
    private TnaPrincipal manager, employee, approver, backup;

    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        var f = DatabaseFixture.start();
        p.add("spring.datasource.url", f::jdbcUrl);
        p.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        p.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        p.add("spring.datasource.hikari.maximum-pool-size", () -> 5);
        p.add("tna.auth.url", f::jdbcUrl);
        p.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        p.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    @BeforeEach void company() {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        today = LocalDate.now(clock.withZone(SEOUL));
        tenant = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 사외 근무 고객사')", tenant, "OUTSIDE-" + tenant);
        manager = member("합성 담당자", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
        employee = member("합성 직원", Set.of("EMPLOYEE"));
        approver = member("합성 승인자", Set.of("EMPLOYEE", "APPROVER"));
        backup = member("합성 대결자", Set.of("EMPLOYEE", "APPROVER"));
        approvers.set(manager, new ApproverForm(employee.employeeId(), approver.employeeId(), today, 0L, "합성 승인 관계", UUID.randomUUID()));
        UUID template = UUID.randomUUID(), schedule = UUID.randomUUID();
        LocalDate from = today.minusDays(14);
        db.update("INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,?,'합성 고정 일정',?,?)",
                tenant, template, template.toString(), manager.accountId(), manager.accountId());
        db.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES (?,?,?,1,?,'합성 버전',?)",
                tenant, schedule, template, from, manager.accountId());
        for (int day = 1; day <= 7; day++) {
            db.update("INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday,start_time,end_time) VALUES (?,?,?,true,TIME '08:00',TIME '17:00')", tenant, schedule, day);
            db.update("INSERT INTO tna.schedule_break(tenant_id,version_id,weekday,sequence,start_time,end_time) VALUES (?,?,?,1,TIME '12:00',TIME '13:00')", tenant, schedule, day);
        }
        db.update("INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,valid_from,reason,created_by,updated_by) VALUES (?,?,?,?,?,'합성 배정',?,?)",
                tenant, UUID.randomUUID(), employee.employeeId(), schedule, from, manager.accountId(), manager.accountId());
        CalendarSeed.period(db, manager, from, today.plusDays(60), "합성 근로일 검토", "");
        db.update("INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,reason,created_by) VALUES (?,?,CAST('127.0.0.1/32' AS cidr),'합성 사무실',?,'합성 근거',?)",
                tenant, UUID.randomUUID(), java.sql.Timestamp.from(Instant.now().minusSeconds(86_400)), manager.accountId());
    }

    @Test void submissionRejectsPastLongAndOverlappingPeriods() {
        assertEquals("지난 날은 출퇴근 정정으로 신청해 주세요.", message(() -> submit("FIELD", today.minusDays(1), today)));
        assertEquals("사외 근무는 31일 이내로 신청해 주세요.", message(() -> submit("FIELD", today, today.plusDays(31))));
        assertEquals("외근·출장·재택 중 하나를 선택해 주세요.", message(() -> submit("TRAVEL", today, today)));
        UUID first = submit("BUSINESS_TRIP", today, today.plusDays(30));
        assertEquals("BUSINESS_TRIP", db.queryForObject("SELECT outside_work_kind FROM tna.approval_request WHERE tenant_id=? AND id=?", String.class, tenant, first));
        assertEquals("같은 기간에 대기 또는 승인된 사외 근무가 있습니다.", conflict(() -> submit("REMOTE", today.plusDays(30), today.plusDays(31))));
        approve(first);
        assertEquals("같은 기간에 대기 또는 승인된 사외 근무가 있습니다.", message(() -> submit("REMOTE", today.plusDays(5), today.plusDays(5))));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM tna.notification WHERE tenant_id=? AND recipient_employee_id=? AND kind='APPROVAL_REQUESTED'",
                Integer.class, tenant, approver.employeeId()));
    }

    @Test void concurrentOverlappingSubmissionsCreateOneRequestAndOneNotification() throws Exception {
        LocalDate overlap = today.plusDays(2);
        String route = route("OUTSIDE_WORK");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = threads.submit(() -> submitOutsideAfter(ready, start, "FIELD", overlap.minusDays(1), overlap, route));
            var b = threads.submit(() -> submitOutsideAfter(ready, start, "REMOTE", overlap, overlap.plusDays(1), route));
            try {
                assertTrue(ready.await(10, TimeUnit.SECONDS));
                start.countDown();
                assertEquals(List.of(200, 409), List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS))
                        .stream().sorted().toList());
            } finally {
                start.countDown();
                a.cancel(true);
                b.cancel(true);
            }
        }
        assertEquals(1, db.queryForObject("""
                SELECT count(*) FROM tna.approval_request WHERE tenant_id=? AND kind='OUTSIDE_WORK' AND status='PENDING'
                """, Integer.class, tenant));
        assertEquals(1, db.queryForObject("""
                SELECT count(*) FROM tna.notification WHERE tenant_id=? AND recipient_employee_id=? AND kind='APPROVAL_REQUESTED'
                """, Integer.class, tenant, approver.employeeId()));
    }

    private int submitOutsideAfter(CountDownLatch ready, CountDownLatch start, String kind, LocalDate from, LocalDate to,
            String route) throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        var result = mvc.perform(post("/me/outside-work/submit").with(as(employee)).with(csrf())
                .contentType("application/json").content(json(kind, from, to, route)));
        int response = result.andReturn().getResponse().getStatus();
        if (response == 409) {
            result.andExpect(jsonPath("$.message").value("같은 기간에 대기 또는 승인된 사외 근무가 있습니다."));
        }
        return response;
    }

    @Test void fullDayLeaveBlocksButHalfDayLeaveAllowsOutsideWork() {
        UUID bucket = flow.openBucket(manager, new BucketForm(employee.employeeId(), today.minusDays(7), today.minusDays(7), today.plusDays(60), 5,
                "합성 기초 근거", "합성 기초", UUID.randomUUID()));
        flow.submitLeave(employee, new LeaveForm(bucket, today.plusDays(10), today.plusDays(10), null, "합성 연차", UUID.randomUUID()));
        flow.submitLeave(employee, new LeaveForm(bucket, today.plusDays(12), today.plusDays(12), null, "합성 반차", UUID.randomUUID(), "AM"));
        assertEquals("같은 기간에 대기 또는 승인된 하루 휴가가 있습니다. 반차와는 함께 신청할 수 있습니다.",
                message(() -> submit("FIELD", today.plusDays(9), today.plusDays(11))));
        assertNotNull(submit("FIELD", today.plusDays(12), today.plusDays(12)));
    }

    @Test void closedMonthIsRejected() {
        db.update("""
                INSERT INTO tna.attendance_month_closure(tenant_id,id,month_start,version,status,reason,actor_account_id,actor_name)
                VALUES (?,?,?,1,'CLOSED','합성 마감',?,'합성 담당자')""", tenant, UUID.randomUUID(), today.withDayOfMonth(1), manager.accountId());
        assertEquals(409, status(() -> submit("REMOTE", today, today)));
    }

    @Test void withdrawRejectAndReassignFollowTheExistingWorkflow() {
        UUID withdrawn = submit("FIELD", today.plusDays(1), today.plusDays(1));
        flow.withdraw(employee, withdrawn, new DecisionForm("WITHDRAW", version(withdrawn), "합성 철회", UUID.randomUUID()));
        UUID rejected = submit("FIELD", today.plusDays(1), today.plusDays(1));
        flow.reassign(manager, rejected, new ReassignForm(backup.employeeId(), version(rejected), "합성 대결", UUID.randomUUID()));
        assertEquals(403, status(() -> flow.decide(approver, rejected, new DecisionForm("REJECT", version(rejected), "이전 결재자", UUID.randomUUID()))));
        flow.decide(backup, rejected, new DecisionForm("REJECT", version(rejected), "합성 반려", UUID.randomUUID()));
        assertEquals("REJECTED", db.queryForObject("SELECT status FROM tna.approval_request WHERE tenant_id=? AND id=?", String.class, tenant, rejected));
        assertNotNull(submit("FIELD", today.plusDays(1), today.plusDays(1)));
    }

    @Test void finalApprovalAndCancellationSwitchTheEffectAndFlagTheDays() {
        UUID request = submit("BUSINESS_TRIP", today.plusDays(1), today.plusDays(3));
        approve(request);
        assertEquals("EFFECTIVE", effect(request));
        assertEquals(3, flagged(today.plusDays(1), today.plusDays(3)));
        db.update("UPDATE tna.day_input_revision SET recalculation_required=false WHERE tenant_id=? AND employee_id=?", tenant, employee.employeeId());
        UUID cancellation = cancel(request);
        assertEquals("이미 대기 중인 취소가 있습니다.", conflict(() -> cancel(request)));
        assertEquals("EFFECTIVE", effect(request));
        approve(cancellation);
        assertEquals("CANCELED", effect(request));
        assertEquals("EFFECTIVE", effect(cancellation));
        assertEquals(3, flagged(today.plusDays(1), today.plusDays(3)));
        assertNotNull(submit("REMOTE", today.plusDays(2), today.plusDays(2)));
    }

    @Test void employeePageSubmitEndpointAdminScopeAndDetailCancelShowOutsideWork() throws Exception {
        String route = route("OUTSIDE_WORK");
        mvc.perform(post("/me/outside-work/submit").with(as(employee)).with(csrf()).contentType("application/json")
                        .content(json("FIELD", today.minusDays(1), today, route)))
                .andExpect(MockMvcResultMatchers.status().is(422)).andExpect(jsonPath("$.message").value("지난 날은 출퇴근 정정으로 신청해 주세요."));
        String body = mvc.perform(post("/me/outside-work/submit").with(as(employee)).with(csrf()).contentType("application/json")
                        .content(json("FIELD", today, today, route)))
                .andExpect(MockMvcResultMatchers.status().isOk()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1"));
        mvc.perform(get("/me/outside-work").with(as(employee)).accept(PAGE)).andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.outsideWork.today").value(today.toString()))
                .andExpect(jsonPath("$.data.outsideWork.requests[0].id").value(id.toString()))
                .andExpect(jsonPath("$.data.outsideWork.requests[0].outsideWorkKind").value("FIELD"));
        mvc.perform(get("/admin/requests").param("scope", "OUTSIDE_WORK").with(as(manager)).accept(PAGE)).andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.title").value("사외 근무 현황"))
                .andExpect(jsonPath("$.data.requests.length()").value(1))
                .andExpect(jsonPath("$.data.requests[0].formCode").value("E01"));
        approve(id);
        mvc.perform(get("/requests/{id}", id).with(as(employee)).accept(PAGE)).andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.canCancel").value(true))
                .andExpect(jsonPath("$.data.canCancelException").value(false))
                .andExpect(jsonPath("$.data.cancelApproval.formCode").value("E02"));
    }

    @Test void offNetworkClockingNeedsAnEffectiveApprovedOutsideWorkToday() throws Exception {
        var denied = assertThrows(OrgException.class, () -> clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE));
        assertEquals(403, denied.status());
        assertEquals("사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.", denied.getMessage());
        UUID request = submit("FIELD", today, today);
        assertEquals(403, status(() -> clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE)));
        approve(request);
        UUID in = clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE);
        assertEquals(Map.of("source", "OUTSIDE", "network", "", "request", request.toString(), "ip", OUTSIDE), event(in));
        UUID out = clocks.record(employee, "OUT", UUID.randomUUID(), OFFICE);
        assertEquals("IP", event(out).get("source"));
        assertEquals(Map.of(in, "FIELD"), worktime.outsideEvents(employee, employee.employeeId(), today));
        mvc.perform(get("/me/attendance").with(as(employee)).accept(PAGE)).andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.outsideWork.kind").value("FIELD"))
                .andExpect(jsonPath("$.data.outsideEvents['" + in + "']").value("FIELD"));
    }

    @Test void approvedCancellationClosesOffNetworkClockingAndKeepsEarlierRecords() {
        UUID request = submit("REMOTE", today, today);
        approve(request);
        UUID in = clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE);
        approve(cancel(request));
        assertEquals(403, status(() -> clocks.record(employee, "OUT", UUID.randomUUID(), OUTSIDE)));
        assertEquals("OUTSIDE", event(in).get("source"));
        assertNull(clocks.outsideWorkToday(employee));
    }

    @Test void businessTripApprovalCountsTheScheduledDayAndCancellationRemovesIt() throws Exception {
        UUID request = submit("BUSINESS_TRIP", today, today);
        approveOverHttp(request);
        var trip = latestToday();
        assertEquals(28_800_000L, trip.get("actual_work_millis")); // 08~17, 휴게 12~13
        assertNull(trip.get("absence"));
        assertEquals("CALC-4", trip.get("rule_version"));
        assertTrue(trip.get("reason_codes").toString().contains("BUSINESS_TRIP_SCHEDULED_WORK"), trip.get("reason_codes").toString());
        approveOverHttp(cancel(request));
        assertNull(latestToday().get("actual_work_millis"));
    }

    @Test void aSinglePunchTripDayIsNotAMonthEndReviewDay() {
        LocalDate yesterday = today.minusDays(1);
        approveTripWithOnlyArrival(yesterday);
        worktime.recalculate(manager, employee.employeeId(), yesterday, yesterday, UUID.randomUUID(), "합성 출장 재집계");
        assertEquals(28_800_000L, db.queryForObject("""
                SELECT actual_work_millis FROM tna.day_result WHERE tenant_id=? AND employee_id=? AND work_date=?
                ORDER BY result_revision DESC LIMIT 1""", Long.class, tenant, employee.employeeId(), yesterday)); // 08~17, 휴게 12~13
        var page = monthEnd.read(manager, YearMonth.from(yesterday).toString(), null, "E-" + employee.employeeId(), "ALL", 0);
        assertNull(page.error());
        assertTrue(page.rows().stream().noneMatch(row -> row.workDate().equals(yesterday)), page.rows().toString());
    }

    @Test void aTripDayWithoutRecordsRequiresItsResultBeforeMonthClose() {
        LocalDate yesterday = today.minusDays(1);
        UUID trip = submit("BUSINESS_TRIP", today, today);
        approve(trip);
        db.update("UPDATE tna.approval_request SET from_date=? WHERE tenant_id=? AND id=?", yesterday, tenant, trip);

        YearMonth month = YearMonth.from(yesterday);
        String employeeNo = "E-" + employee.employeeId();
        var uncalculated = monthEnd.read(manager, month.toString(), null, employeeNo, "UNCALCULATED", 0);
        assertNull(uncalculated.error());
        var tripDay = uncalculated.rows().stream().filter(row -> row.workDate().equals(yesterday)).findFirst().orElseThrow();
        assertEquals(List.of("UNCALCULATED"), tripDay.reasons());

        worktime.recalculate(manager, employee.employeeId(), yesterday, yesterday, UUID.randomUUID(), "합성 출장 재집계");
        var monthDay = worktime.month(employee, employee.employeeId(), month).days().get(yesterday.getDayOfMonth() - 1);
        assertEquals(28_800_000L, monthDay.result().actualWorkMillis());
        assertNull(monthDay.result().attendance().absence());
        var completed = monthEnd.read(manager, month.toString(), null, employeeNo, "ALL", 0);
        assertTrue(completed.rows().stream().noneMatch(row -> row.workDate().equals(yesterday)), completed.rows().toString());
    }

    @Test void aSinglePunchTripDayIsExcludedFromCheckoutFollowUpsUntilCancellation() throws Exception {
        LocalDate yesterday = today.minusDays(1);
        UUID trip = approveTripWithOnlyArrival(yesterday);
        assertAll(
                () -> mvc.perform(get("/company/attendance").param("view", "checkout").param("date", yesterday.toString())
                                .with(as(manager)).accept(PAGE))
                        .andExpect(MockMvcResultMatchers.status().isOk())
                        .andExpect(jsonPath("$.data.checkoutOperations.rows").isEmpty()),
                () -> requestCheckoutFollowUp(yesterday).andExpect(MockMvcResultMatchers.status().isConflict()));

        approve(cancel(trip));
        mvc.perform(get("/company/attendance").param("view", "checkout").param("date", yesterday.toString())
                        .with(as(manager)).accept(PAGE))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.checkoutOperations.rows[0].recordState").value("MISSING"))
                .andExpect(jsonPath("$.data.checkoutOperations.rows[0].outsideKind").value("BUSINESS_TRIP"));
        requestCheckoutFollowUp(yesterday).andExpect(MockMvcResultMatchers.status().isOk());
    }

    private ResultActions requestCheckoutFollowUp(LocalDate date) throws Exception {
        return mvc.perform(post("/admin/attendance/follow-ups").with(as(manager)).with(csrf()).contentType("application/json")
                .content("""
                        {"employeeId":"%s","workDate":"%s","reason":"합성 누락 보완","commandId":"%s"}
                        """.formatted(employee.employeeId(), date, UUID.randomUUID())));
    }

    private UUID approveTripWithOnlyArrival(LocalDate yesterday) {
        UUID request = submit("BUSINESS_TRIP", today, today);
        approve(request);
        db.update("UPDATE tna.approval_request SET from_date=? WHERE tenant_id=? AND id=?", yesterday, tenant, request);
        Instant at = yesterday.atTime(8, 0).atZone(SEOUL).toInstant();
        db.update("""
                INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,client_command_id,
                    source,validated_ip,outside_request_id,assigned_work_date) VALUES (?,?,?,'IN',?,?,?,'OUTSIDE',CAST(? AS inet),?,?)""",
                tenant, UUID.randomUUID(), employee.employeeId(), java.sql.Timestamp.from(at), java.sql.Timestamp.from(at),
                UUID.randomUUID(), OUTSIDE, request, yesterday);
        db.update("INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision) VALUES (?,?,?,1,0)",
                tenant, employee.employeeId(), yesterday);
        return request;
    }

    @Test void approvalRechecksFullDayLeaveSubmittedAfterTheOutsideWork() {
        UUID request = submit("FIELD", today.plusDays(2), today.plusDays(2));
        UUID bucket = flow.openBucket(manager, new BucketForm(employee.employeeId(), today.minusDays(7), today.minusDays(7), today.plusDays(60), 5,
                "합성 기초 근거", "합성 기초", UUID.randomUUID()));
        flow.submitLeave(employee, new LeaveForm(bucket, today.plusDays(2), today.plusDays(2), null, "합성 연차", UUID.randomUUID()));
        assertEquals("같은 기간에 대기 또는 승인된 하루 휴가가 있습니다. 반차와는 함께 신청할 수 있습니다.", conflict(() -> approve(request)));
        assertEquals("PENDING", db.queryForObject("SELECT status FROM tna.approval_request WHERE tenant_id=? AND id=?", String.class, tenant, request));
    }

    @Test void offNetworkClockingRejectsOtherEmployeesFutureRejectedAndWithdrawnRequests() {
        TnaPrincipal colleague = member("합성 동료", Set.of("EMPLOYEE"));
        approvers.set(manager, new ApproverForm(colleague.employeeId(), approver.employeeId(), today, 0L, "합성 승인 관계", UUID.randomUUID()));
        approve(flow.submitOutsideWork(colleague, "FIELD", today, today, "합성 동료 외근",
                flow.formPreview(colleague, null, "OUTSIDE_WORK").routeToken(), UUID.randomUUID()));
        assertOffNetworkDenied();
        approve(submit("FIELD", today.plusDays(1), today.plusDays(1)));
        assertOffNetworkDenied();
        UUID rejected = submit("FIELD", today, today);
        flow.decide(approver, rejected, new DecisionForm("REJECT", version(rejected), "합성 반려", UUID.randomUUID()));
        assertOffNetworkDenied();
        UUID withdrawn = submit("REMOTE", today, today);
        flow.withdraw(employee, withdrawn, new DecisionForm("WITHDRAW", version(withdrawn), "합성 철회", UUID.randomUUID()));
        assertOffNetworkDenied();
    }

    @Test void pendingCancellationKeepsOffNetworkClockingOpen() {
        UUID request = submit("REMOTE", today, today);
        approve(request);
        cancel(request);
        UUID in = clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE);
        assertEquals("OUTSIDE", event(in).get("source"));
        assertEquals(request.toString(), event(in).get("request"));
    }

    @Test void offNetworkRejectionKeepsTheClockPagesAndCarriesTheServerMessage() throws Exception {
        String denied = "사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.";
        mvc.perform(post("/me/attendance/events").with(as(employee)).with(csrf()).with(from(OUTSIDE))
                        .param("eventKind", "IN").param("commandId", UUID.randomUUID().toString()))
                .andExpect(MockMvcResultMatchers.status().isSeeOther()).andExpect(MockMvcResultMatchers.redirectedUrl("/me/attendance"))
                .andExpect(MockMvcResultMatchers.flash().attribute("error", denied));
        mvc.perform(post("/me/attendance/events").with(as(employee)).with(csrf()).with(from(OUTSIDE))
                        .param("eventKind", "IN").param("commandId", UUID.randomUUID().toString()).param("returnTo", "home"))
                .andExpect(MockMvcResultMatchers.status().isSeeOther()).andExpect(MockMvcResultMatchers.redirectedUrl("/me/home?clockError=403"))
                .andExpect(MockMvcResultMatchers.flash().attribute("clockErrorMessage", denied));
        mvc.perform(get("/me/attendance").with(as(employee)).flashAttr("error", denied).accept(PAGE))
                .andExpect(MockMvcResultMatchers.status().isOk()).andExpect(jsonPath("$.data.error").value(denied))
                .andExpect(jsonPath("$.data.inCommand").exists());
        mvc.perform(get("/me/home").param("clockError", "403").with(as(employee)).flashAttr("clockErrorMessage", denied).accept(PAGE))
                .andExpect(MockMvcResultMatchers.status().isOk()).andExpect(jsonPath("$.data.clockErrorMessage").value(denied));
    }

    @Test void checkoutOperationsMarkTheOutsideArrivalOnly() throws Exception {
        LocalDate yesterday = today.minusDays(1);
        TnaPrincipal colleague = member("합성 동료", Set.of("EMPLOYEE"));
        db.update("""
                INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,valid_from,reason,created_by,updated_by)
                SELECT tenant_id,?,?,schedule_version_id,valid_from,reason,created_by,updated_by FROM tna.schedule_assignment
                WHERE tenant_id=? AND employee_id=?""", UUID.randomUUID(), colleague.employeeId(), tenant, employee.employeeId());
        UUID request = submit("FIELD", today, today);
        approve(request);
        db.update("UPDATE tna.approval_request SET from_date=? WHERE tenant_id=? AND id=?", yesterday, tenant, request);
        UUID network = db.queryForObject("SELECT id FROM tna.allowed_network WHERE tenant_id=?", UUID.class, tenant);
        var at = java.sql.Timestamp.from(yesterday.atTime(8, 0).atZone(SEOUL).toInstant());
        db.update("""
                INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,client_command_id,
                    source,validated_ip,outside_request_id,assigned_work_date) VALUES (?,?,?,'IN',?,?,?,'OUTSIDE',CAST(? AS inet),?,?)""",
                tenant, UUID.randomUUID(), employee.employeeId(), at, at, UUID.randomUUID(), OUTSIDE, request, yesterday);
        db.update("""
                INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,client_command_id,
                    source,validated_ip,network_id,assigned_work_date) VALUES (?,?,?,'IN',?,?,?,'IP',CAST(? AS inet),?,?)""",
                tenant, UUID.randomUUID(), colleague.employeeId(), at, at, UUID.randomUUID(), OFFICE, network, yesterday);
        for (TnaPrincipal member : new TnaPrincipal[] {employee, colleague})
            db.update("INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision) VALUES (?,?,?,1,0)",
                    tenant, member.employeeId(), yesterday);
        mvc.perform(get("/company/attendance").param("view", "checkout").param("date", yesterday.toString()).with(as(manager)).accept(PAGE))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.checkoutOperations.rows.length()").value(2))
                .andExpect(jsonPath("$.data.checkoutOperations.rows[?(@.outsideKind == 'FIELD')].employeeId")
                        .value(org.hamcrest.Matchers.contains(employee.employeeId().toString())));
    }

    @Test void aPendingCancellationHidesTheCancelAction() throws Exception {
        UUID request = submit("REMOTE", today.plusDays(1), today.plusDays(1));
        approve(request);
        cancel(request);
        mvc.perform(get("/requests/{id}", request).with(as(employee)).accept(PAGE)).andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(jsonPath("$.data.canCancel").value(false));
    }

    private void assertOffNetworkDenied() {
        var denied = assertThrows(OrgException.class, () -> clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE));
        assertEquals(403, denied.status());
        assertEquals("사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.", denied.getMessage());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM tna.attendance_event WHERE tenant_id=? AND employee_id=?",
                Integer.class, tenant, employee.employeeId()));
    }

    private void approveOverHttp(UUID request) throws Exception {
        mvc.perform(post("/requests/{id}/approve", request).with(as(approver)).with(csrf())
                        .param("expectedVersion", Long.toString(version(request))).param("reason", "합성 최종 승인")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(MockMvcResultMatchers.status().isSeeOther());
    }

    private Map<String, Object> latestToday() {
        return db.queryForMap("""
                SELECT actual_work_millis, absence, rule_version, reason_codes::text AS reason_codes FROM tna.day_result
                WHERE tenant_id=? AND employee_id=? AND work_date=? ORDER BY result_revision DESC LIMIT 1""",
                tenant, employee.employeeId(), today);
    }

    private Map<String, String> event(UUID id) {
        return db.queryForMap("""
                SELECT source, coalesce(network_id::text,'') AS network, coalesce(outside_request_id::text,'') AS request, host(validated_ip) AS ip
                FROM tna.attendance_event WHERE tenant_id=? AND id=?""", tenant, id)
                .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().toString()));
    }

    private UUID submit(String kind, LocalDate from, LocalDate to) {
        return flow.submitOutsideWork(employee, kind, from, to, "합성 사외 근무", route("OUTSIDE_WORK"), UUID.randomUUID());
    }
    private String route(String kind) { return flow.formPreview(employee, null, kind).routeToken(); }
    private void approve(UUID request) {
        flow.decide(approver, request, new DecisionForm("APPROVE", version(request), "합성 승인", UUID.randomUUID()));
    }
    private UUID cancel(UUID original) {
        return flow.requestCancellation(employee, original, new CancelForm(false, version(original), "합성 취소", UUID.randomUUID()), route("CANCEL_OUTSIDE_WORK"));
    }
    private long version(UUID request) {
        return db.queryForObject("SELECT version FROM tna.approval_request WHERE tenant_id=? AND id=?", Long.class, tenant, request);
    }
    private String effect(UUID request) {
        return db.queryForObject("SELECT effect_status FROM tna.request_effect WHERE tenant_id=? AND request_id=?", String.class, tenant, request);
    }
    private int flagged(LocalDate from, LocalDate to) {
        return db.queryForObject("""
                SELECT count(*) FROM tna.day_input_revision WHERE tenant_id=? AND employee_id=? AND recalculation_required
                  AND work_date BETWEEN ? AND ?""", Integer.class, tenant, employee.employeeId(), from, to);
    }
    private static String json(String kind, LocalDate from, LocalDate to, String route) {
        return "{\"kind\":\"" + kind + "\",\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"reason\":\"합성 외근\",\"routeToken\":\""
                + route + "\",\"commandId\":\"" + UUID.randomUUID() + "\"}";
    }
    private static int status(Runnable action) { return assertThrows(OrgException.class, action::run).status(); }
    private static String message(Runnable action) { return assertThrows(OrgException.class, action::run).getMessage(); }
    private static String conflict(Runnable action) {
        var error = assertThrows(OrgException.class, action::run);
        assertEquals(409, error.status());
        return error.getMessage();
    }

    private TnaPrincipal member(String name, Set<String> roles) {
        UUID employeeId = UUID.randomUUID(), account = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                tenant, employeeId, "E-" + employeeId, name, today.minusYears(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?, 'synthetic-unused-password-hash')",
                tenant, account, employeeId, account + "@example.test");
        for (String role : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, account, role);
        return new TnaPrincipal(tenant, account, employeeId, 1, roles, Instant.now());
    }

    private static RequestPostProcessor from(String address) {
        return request -> { request.setRemoteAddr(address); return request; };
    }

    private static RequestPostProcessor as(TnaPrincipal actor) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
    }
}
