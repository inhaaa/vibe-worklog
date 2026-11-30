package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.AccountData.ApproverForm;
import kr.tna.org.ApproverService;
import kr.tna.org.OrgException;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.request.LeaveWorkflowMapper;
import kr.tna.request.AnnualLeaveCycleData.PostForm;
import kr.tna.request.AnnualLeaveCycleData.RuleForm;
import kr.tna.request.AnnualLeaveCycleMapper;
import kr.tna.request.AnnualLeaveCycleService;
import kr.tna.request.LeaveAttributionMapper;
import kr.tna.request.LeaveAttributionData;
import kr.tna.request.LeaveAttributionService;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.OrgCommands;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.org.ApproverMapper;
import kr.tna.request.RequestData.*;
import kr.tna.schedule.ScheduleData.*;
import kr.tna.schedule.ScheduleService;
import kr.tna.schedule.WorkGroupData.*;
import kr.tna.schedule.WorkGroupService;
import kr.tna.schedule.WorkGroupAssignmentService;
import kr.tna.schedule.WorkTimeCodeData;
import kr.tna.schedule.WorkTimeCodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class LeaveWorkflowIT {
    @Autowired LeaveWorkflowService workflow;
    @Autowired ScheduleService schedules;
    @Autowired WorkGroupService groups;
    @Autowired WorkGroupAssignmentService memberships;
    @Autowired WorkTimeCodeService timeCodes;
    @Autowired ApproverService approvers;
    @Autowired ClockService clocks;
    @Autowired LeaveWorkflowMapper workflowMapper;
    @Autowired BusinessCommands businessCommands;
    @Autowired OrgCommands administrativeCommands;
    @Autowired EmployeeAdminMapper workflowEmployees;
    @Autowired ApproverMapper workflowApprovers;
    @Autowired AnnualLeaveCycleService annualCycles;
    @Autowired kr.tna.request.EmploymentAccrualService monthlyAccrual;
    @Autowired kr.tna.request.EmploymentAccrualMapper monthlyMapper;
    @Autowired kr.tna.worktime.WorktimeService worktime;
    @Autowired AnnualLeaveCycleMapper annualCycleMapper;
    @Autowired LeaveAttributionMapper attributionMapper;
    @Autowired LeaveAttributionService attributions;
    @Autowired kr.tna.common.tenant.TenantTransactions tenantTransactions;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("dataSource") javax.sql.DataSource appSource;
    private JdbcTemplate db;
    private UUID tenant;
    private TnaPrincipal manager,employee,approver,replacement;
    private LocalDate today,date,correctionDate;

    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        var f=DatabaseFixture.start();
        p.add("spring.datasource.url",f::jdbcUrl);p.add("spring.datasource.username",()->DatabaseFixture.APP_USER);p.add("spring.datasource.password",()->DatabaseFixture.APP_PASSWORD);
        p.add("spring.datasource.hikari.maximum-pool-size",()->5);
        p.add("tna.auth.url",f::jdbcUrl);p.add("tna.auth.username",()->DatabaseFixture.AUTH_USER);p.add("tna.auth.password",()->DatabaseFixture.AUTH_PASSWORD);
    }
    @BeforeEach void identitiesAndReviewedInputs() {
        db=new JdbcTemplate(DatabaseFixture.start().adminDataSource());today=LocalDate.now(ZoneId.of("Asia/Seoul"));date=today.plusDays(2);correctionDate=today.minusDays(1);
        tenant=UUID.randomUUID();db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 휴가 고객사')",tenant,"WF-"+tenant);
        manager=member(Set.of("EMPLOYEE","ATTENDANCE_ADMIN"));employee=member(Set.of("EMPLOYEE"));
        approver=member(Set.of("EMPLOYEE","APPROVER"));replacement=member(Set.of("EMPLOYEE","APPROVER"));
        approvers.set(manager,new ApproverForm(employee.employeeId(),approver.employeeId(),today,0L,"합성 승인자",UUID.randomUUID()));
        var days=java.util.stream.IntStream.rangeClosed(1,7).mapToObj(i->new DayForm(i,true,"09:00","18:00","12:00-13:00")).toList();
        UUID template=schedules.create(manager,new TemplateForm("WF-"+UUID.randomUUID(),"가상 날짜 테스트",today,days,null,"합성 일정",UUID.randomUUID()));
        UUID version=schedules.versions(manager,template).getFirst().id();
        schedules.assign(manager,employee.employeeId(),new AssignmentForm(version,today,employeeVersion(),"합성 배정",UUID.randomUUID()));
        CalendarSeed.period(db, manager, today,today.plusDays(30), "합성 검토 자료", "");
    }

    @Test void halfDaysShareOneDayAndOnlyOverlappingPartsAreBlocked() {
        UUID bucket = bucket(2);
        var am = new LeaveForm(bucket,date,date,null,"오전 반차",UUID.randomUUID(),"AM");
        var pm = new LeaveForm(bucket,date,date,null,"오후 반차",UUID.randomUUID(),"PM");
        var preview = workflow.previewLeave(employee,am);
        assertEquals(0.5,preview.quantityDays());
        UUID morning = workflow.submitLeave(employee,am);
        assertEquals(morning,workflow.submitLeave(employee,am));
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,am.reason(),am.commandId(),"PM")));
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"중복 오전",UUID.randomUUID(),"AM")));
        assertStatus(409,()->leave(bucket,date));
        UUID afternoon = workflow.submitLeave(employee,pm);
        assertEquals(1,workflow.buckets(employee,employee.employeeId()).getFirst().pendingDays());
        approve(morning);
        assertEquals("AM",workflow.get(employee,morning).request().leavePart());
        assertEquals(0.5,workflow.get(employee,morning).days().getFirst().quantityDays());
        assertEquals(1.5,balance(bucket));
        assertEquals(0.5,workflow.buckets(employee,employee.employeeId()).getFirst().futureApprovedDays());
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"승인된 오전",UUID.randomUUID(),"AM")));
        approve(afternoon);
        UUID cancel = workflow.requestCancellation(employee,morning,new CancelForm(false,1L,"오전만 취소",UUID.randomUUID()));
        assertEquals("AM",workflow.get(employee,cancel).request().leavePart());
        assertEquals(0.5,workflow.get(employee,cancel).request().quantityDays());
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"취소 결재 중인 오전",UUID.randomUUID(),"AM")));
        approve(cancel);
        assertEquals(1.5,balance(bucket));
        assertEquals("EFFECTIVE",workflow.get(employee,afternoon).request().effectStatus());
        assertStatus(409,()->leave(bucket,date));
        assertNotNull(workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"취소된 오전 재신청",UUID.randomUUID(),"AM")));
    }

    @Test void rejectedAndWithdrawnHalfDaysReleaseOnlyTheirSlot() {
        UUID bucket = bucket(1);
        UUID rejected = workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"오후",UUID.randomUUID(),"PM"));
        workflow.decide(approver,rejected,new DecisionForm("REJECT",0L,"반려",UUID.randomUUID()));
        UUID withdrawn = workflow.submitLeave(employee,new LeaveForm(bucket,date,date,rejected,"다시 신청",UUID.randomUUID(),"PM"));
        workflow.withdraw(employee,withdrawn,new DecisionForm("WITHDRAW",0L,"직원 철회",UUID.randomUUID()));
        assertNotNull(workflow.submitLeave(employee,new LeaveForm(bucket,date,date,withdrawn,"오후 재신청",UUID.randomUUID(),"PM")));
        assertEquals(1,balance(bucket));
        assertEquals(0,count("tna.leave_ledger","entry_kind='USE'"));
    }

    @Test void concurrentApprovalsAndCancellationUseTheEmployeesGrantedBucket() throws Exception {
        UUID bucket = annualBucket("0.5", "0");
        UUID first = workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"첫 반차",UUID.randomUUID(),"AM"));
        var next = date.plusDays(1);
        UUID second = workflow.submitLeave(employee,new LeaveForm(bucket,next,next,null,"다른 날 반차",UUID.randomUUID(),"AM"));
        var startBoth = new CountDownLatch(1);
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var one=pool.submit(()->approveAfter(startBoth,first));
            var two=pool.submit(()->approveAfter(startBoth,second));
            startBoth.countDown();
            assertEquals(1,one.get(15,TimeUnit.SECONDS)+two.get(15,TimeUnit.SECONDS));
        }
        var used=annualCycles.ledger(employee,null);
        assertEquals(0,used.availableDays().signum());
        assertEquals(1,used.entries().stream().filter(e->e.bucketId().equals(bucket) && e.entryKind().equals("USE")).count());
        UUID approved=workflow.get(employee,first).request().status().equals("APPROVED")?first:second;
        UUID cancel=workflow.requestCancellation(employee,approved,new CancelForm(false,1L,"일정 취소",UUID.randomUUID()));
        approve(cancel);
        var restored=annualCycles.ledger(employee,null);
        assertEquals(0,new BigDecimal("0.5").compareTo(restored.availableDays()));
        assertEquals(1,restored.entries().stream().filter(e->e.bucketId().equals(bucket) && e.entryKind().equals("RESTORE")).count());
        assertEquals(1,count("tna.leave_ledger","bucket_id='"+bucket+"' AND reverses_entry_id IS NOT NULL"));
    }

    @Test void postExpiryCancellationBeforeSettlementIsKeptInTheOriginalBucketForReview() {
        UUID oldBucket=annualBucket("1","10");
        UUID request=workflow.submitLeave(employee,new LeaveForm(oldBucket,date,date,null,"오전 연차",UUID.randomUUID(),"AM"));
        approve(request);
        LocalDate boundary=today.withDayOfMonth(1).plusYears(1);
        var zone=ZoneId.of("Asia/Seoul");
        var nextClock=Clock.fixed(boundary.atTime(9,0).atZone(zone).toInstant(),zone);
        var futureAdmin=new OrgCommands(tenantTransactions,appSource,nextClock);
        var futureCycles=new AnnualLeaveCycleService(annualCycleMapper,workflowMapper,attributionMapper,futureAdmin,businessCommands,worktime);
        var futureWorkflow=new LeaveWorkflowService(workflowMapper,businessCommands,futureAdmin,workflowEmployees,workflowApprovers,clocks,nextClock,requestForms);
        var earlier=futureCycles.preview(manager,boundary.getYear());
        UUID cancel=futureWorkflow.requestCancellation(manager,request,new CancelForm(true,1L,"기존 승인 예외 취소",UUID.randomUUID()));
        futureWorkflow.decide(approver,cancel,new DecisionForm("APPROVE",0L,"예외 취소 최종 승인",UUID.randomUUID()));
        assertStatus(409,()->futureCycles.post(manager,new PostForm(earlier.year(),earlier.token(),"변경 전 미리보기",UUID.randomUUID())));
        var reviewed=futureCycles.preview(manager,boundary.getYear());
        var employeeRow=reviewed.rows().stream().filter(r->r.employeeId().equals(employee.employeeId())).findFirst().orElseThrow();
        assertEquals(0,new BigDecimal("0.5").compareTo(employeeRow.carryDays()));
        // 다음 회계연도 산정기간은 근태가 아직 없어 확인 필요 행이다. 담당자가 골라 법정 일수로 반영한다(설계 §4.1·결정 13).
        futureCycles.post(manager,new PostForm(reviewed.year(),null,reviewed.token(),"당시 잔여만 이월",UUID.randomUUID(),List.of(employee.employeeId())));
        var ledger=futureCycles.ledger(employee,boundary.getYear());
        // 부여는 근속 2년차 법정 15일이다(설계 §3). 예전 규칙 부여 1일 + 이월 0.5일 = 1.5일이 15 + 0.5일이 된다.
        assertEquals(0,new BigDecimal("15.5").compareTo(ledger.availableDays()));
        assertEquals(0.5,balance(oldBucket));
        assertTrue(ledger.entries().stream().anyMatch(e->e.bucketId().equals(oldBucket) && e.entryKind().equals("RESTORE")
                && e.effectiveOn().equals(boundary) && e.entitlementYear()==today.getYear()));
    }

    @ParameterizedTest @ValueSource(strings = {"OPENING","GRANT"})
    void approvedUseOfAnOpeningOrGrantCanBeMatchedToTheEarnedMonthWithoutChangingTheRemainingDays(String kind) {
        var joined = today.withDayOfMonth(1).minusMonths(2);
        db.update("UPDATE tna.employee SET joined_on=? WHERE tenant_id=? AND id=?",joined,tenant,employee.employeeId());
        UUID source;
        if (kind.equals("GRANT")) source = annualBucket("1","0");
        else {
            source = workflow.openBucket(manager,new BucketForm(employee.employeeId(),today,today,null,1,"이관 당시 기초 1일","기초 이관",UUID.randomUUID()));
            attributions.save(manager,source,new LeaveAttributionData.Form(0L,"CONFIRMED",today.getYear(),true,"원장 귀속","이관 원장 대조",UUID.randomUUID()));
        }
        approve(leave(source,date));
        assertEquals(0,balance(source));
        var preview = monthlyAccrual.preview(manager,employee.employeeId());
        var period = preview.periods().getLast();
        assertTrue(preview.openingSources().stream().anyMatch(s -> source.equals(s.bucketId())));
        monthlyAccrual.post(manager,new kr.tna.request.EmploymentAccrualData.PostForm(employee.employeeId(),period.accrualOn(),
                "INCLUDED","선부여 원장과 개근일 대조",period.token(),UUID.randomUUID(),source));
        assertEquals(0,annualCycles.ledger(employee,null).availableDays().signum());
        assertEquals(1,count("tna.leave_ledger","entry_kind='USE'"));
        assertEquals(1,count("tna.leave_ledger","entry_kind='MONTHLY_ACCRUAL' AND signed_quantity_days=0"));
    }

    @Test void monthlyLeaveMustCoverEachUsageDateAtSubmissionAndAtDelayedApproval() {
        var joined = today.withDayOfMonth(1).minusMonths(2);
        db.update("UPDATE tna.employee SET joined_on=? WHERE tenant_id=? AND id=?",joined,tenant,employee.employeeId());
        annualCycles.saveRule(manager,new RuleForm(0L,"FISCAL",joined.getMonthValue(),BigDecimal.ONE,"합성 회계연도",UUID.randomUUID()));
        var initial = monthlyAccrual.preview(manager,employee.employeeId()).periods().getFirst();
        monthlyAccrual.post(manager,new kr.tna.request.EmploymentAccrualData.PostForm(employee.employeeId(),initial.accrualOn(),
                "FULL","확인한 월별 출근부",initial.token(),UUID.randomUUID()));
        UUID bucket = annualCycles.ledger(employee,null).entries().getFirst().bucketId();
        LocalDate firstUse = today.withDayOfMonth(today.lengthOfMonth());
        LocalDate lastUse = firstUse.plusDays(1);
        if (lastUse.isAfter(today.plusDays(30))) {
            CalendarSeed.period(db,manager,lastUse,lastUse,"합성 월 경계 자료","");
        }
        var days = new LeaveForm(bucket,firstUse,lastUse,null,"월별 연차 이틀",UUID.randomUUID());
        assertStatus(422,()->workflow.previewLeave(employee,days));
        assertStatus(422,()->workflow.submitLeave(employee,days));
        workflow.adjust(manager,bucket,new AdjustmentForm(1,today,0L,"합성 기초 자료","초기 추가 잔여",UUID.randomUUID()));
        UUID request = workflow.submitLeave(employee,days);
        workflow.adjust(manager,bucket,new AdjustmentForm(-1,today,1L,"합성 재검토","초기 추가분 정정",UUID.randomUUID()));
        LocalDate nextAccrualOn = lastUse.withDayOfMonth(1).plusMonths(1);
        var zone = ZoneId.of("Asia/Seoul");
        var clock = Clock.fixed(nextAccrualOn.atTime(9,0).atZone(zone).toInstant(),zone);
        var administration = new OrgCommands(tenantTransactions,appSource,clock);
        var after = new kr.tna.request.EmploymentAccrualService(monthlyMapper,workflowEmployees,worktime,annualCycleMapper,
                workflowMapper,attributionMapper,administration);
        var next = after.preview(manager,employee.employeeId()).periods().stream()
                .filter(p -> p.accrualOn().equals(nextAccrualOn)).findFirst().orElseThrow();
        after.post(manager,new kr.tna.request.EmploymentAccrualData.PostForm(employee.employeeId(),next.accrualOn(),
                "FULL","다음 달의 출근부",next.token(),UUID.randomUUID()));
        assertEquals(2,balance(bucket));
        var delayed = new LeaveWorkflowService(workflowMapper,businessCommands,administration,workflowEmployees,workflowApprovers,clocks,clock,requestForms);
        OrgException error = assertThrows(OrgException.class,()->delayed.decide(approver,request,new DecisionForm("APPROVE",0L,"지연 결재",UUID.randomUUID())));
        assertEquals(422,error.status());
        assertTrue(error.getMessage().contains("각 사용일"));
        assertEquals("PENDING",workflow.get(employee,request).request().status());
    }

    private UUID annualBucket(String grant,String cap) {
        annualCycles.saveRule(manager,new RuleForm(0L,"FISCAL",today.getMonthValue(),new BigDecimal(cap),"합성 연차 규칙",UUID.randomUUID()));
        // 출근율 판정(설계 §4.1): 입사일~회계연도 시작 전날 산정기간에 근로일 하루를 출근으로 둔다.
        LocalDate start=today.withDayOfMonth(1);
        LocalDate joined=db.queryForObject("SELECT joined_on FROM tna.employee WHERE tenant_id=? AND id=?",LocalDate.class,tenant,employee.employeeId());
        AttendanceSeed.calendar(db,tenantTransactions,clocks,worktime,manager,joined,start.minusDays(1),
                joined.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.MONDAY))).attend(employee.employeeId());
        var preview=annualCycles.preview(manager,today.getYear());
        annualCycles.post(manager,new PostForm(preview.year(),preview.token(),"연차 확정",UUID.randomUUID()));
        var granted=annualCycles.ledger(employee,null).entries().stream().filter(e->e.entryKind().equals("GRANT")).findFirst().orElseThrow();
        long version=db.queryForObject("SELECT version FROM tna.leave_bucket WHERE tenant_id=? AND id=?",Long.class,tenant,granted.bucketId());
        workflow.adjust(manager,granted.bucketId(),new AdjustmentForm(new BigDecimal(grant).subtract(granted.signedQuantityDays()),today,version,
                "합성 시험 잔여","시험 수량 맞춤",UUID.randomUUID()));
        return granted.bucketId();
    }

    @Test void pendingDeductionOrCancellationDefersOnlyItsEmployeeUntilTheDecision() {
        UUID source=annualBucket("0.5","2");
        LocalDate boundary=today.withDayOfMonth(1).plusYears(1);
        var zone=ZoneId.of("Asia/Seoul");
        var futureAdmin=new OrgCommands(tenantTransactions,appSource,Clock.fixed(boundary.atStartOfDay(zone).toInstant(),zone));
        var future=new AnnualLeaveCycleService(annualCycleMapper,workflowMapper,attributionMapper,futureAdmin,businessCommands,worktime);
        int year=boundary.getYear();
        var before=future.preview(manager,year);
        UUID pending=workflow.submitLeave(employee,new LeaveForm(source,date,date,null,"전기 미결재 반차",UUID.randomUUID(),"AM"));
        assertStatus(409,()->future.post(manager,new PostForm(year,before.token(),"결재 전 확인",UUID.randomUUID())));
        var held=future.preview(manager,year);
        assertEquals(1,held.pendingCount());
        assertEquals(2,held.rows().size());
        assertTrue(held.rows().stream().noneMatch(r->r.employeeId().equals(employee.employeeId())));
        // 근태가 없는 다른 두 사원은 확인 필요 행이다. 담당자가 골라 법정 일수로 반영한다(설계 §4.1·결정 13).
        future.post(manager,new PostForm(year,null,held.token(),"다른 사원 부여",UUID.randomUUID(),List.of(approver.employeeId(),replacement.employeeId())));
        assertFalse(future.preview(manager,year).canPost());
        workflow.withdraw(employee,pending,new DecisionForm("WITHDRAW",0L,"대기 철회",UUID.randomUUID()));
        assertEquals(1,future.preview(manager,year).rows().size());
        UUID used=workflow.submitLeave(employee,new LeaveForm(source,date,date,null,"전기 사용 반차",UUID.randomUUID(),"AM"));
        approve(used);
        UUID cancel=workflow.requestCancellation(employee,used,new CancelForm(false,1L,"전기 취소 심사",UUID.randomUUID()));
        var pendingCancel=future.preview(manager,year);
        assertEquals(1,pendingCancel.pendingCount());
        assertFalse(pendingCancel.canPost());
        approve(cancel);
        var reviewed=future.preview(manager,year);
        assertEquals(0,reviewed.pendingCount());
        assertEquals(0,new BigDecimal("0.5").compareTo(reviewed.rows().getFirst().carryDays()));
        future.post(manager,new PostForm(year,null,reviewed.token(),"전기 결재 완료",UUID.randomUUID(),List.of(employee.employeeId())));
        assertTrue(future.preview(manager,year).rows().isEmpty());
        // 부여는 근속 2년차 법정 15일이다(설계 §3). 예전 규칙 부여 0.5일 + 이월 0.5일 = 1.0일이 15 + 0.5일이 된다.
        assertEquals(15.5,future.ledger(employee,year).availableDays().doubleValue());
    }

    @Test void aHalfDayRequiresOneScheduledDayAndASupportedPart() {
        UUID bucket = bucket(1);
        assertStatus(422,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date.plusDays(1),null,"복수일",UUID.randomUUID(),"AM")));
        assertStatus(422,()->workflow.previewLeave(employee,new LeaveForm(bucket,date,date,null,"오타",UUID.randomUUID(),"HOUR")));
        db.update("UPDATE tna.calendar_day SET kind='HOLIDAY' WHERE tenant_id=? AND work_date=?",tenant,date);
        assertStatus(422,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"휴일 반차",UUID.randomUUID(),"PM")));
    }

    @Test void storedDayAndLedgerRejectValuesThatWouldRoundToHalf() {
        UUID bucket = bucket(1);
        UUID leave = workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"오전",UUID.randomUUID(),"AM"));
        approve(leave);
        assertStatus(422,()->workflow.adjust(manager,bucket,new AdjustmentForm(-1,today,1L,"합성 근거","잔여 반일 초과",UUID.randomUUID())));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update(
                "UPDATE tna.leave_request_day SET quantity_days=0.51 WHERE tenant_id=? AND request_id=?",tenant,leave));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update(
                "UPDATE tna.leave_ledger SET signed_quantity_days=-0.51 WHERE tenant_id=? AND bucket_id=? AND entry_kind='USE'",tenant,bucket));
        assertEquals(0.5,balance(bucket));
    }

    @Test void fullDayBlocksMorningAndAfternoonAndHalfDayRequiresRemainingBalanceOnApproval() {
        UUID bucket = bucket(1);
        UUID full = leave(bucket,date);
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"오전",UUID.randomUUID(),"AM")));
        assertStatus(409,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"오후",UUID.randomUUID(),"PM")));
        var next = date.plusDays(1);
        UUID half = workflow.submitLeave(employee,new LeaveForm(bucket,next,next,null,"다음날 오전",UUID.randomUUID(),"AM"));
        approve(full);
        assertStatus(422,()->approve(half));
        assertEquals("PENDING",workflow.get(employee,half).request().status());
        assertEquals(0,balance(bucket));
    }

    @Test void approvedFutureLeaveShowsBothSchedulesAndPreservesItsLedger() {
        UUID bucket = bucket(3);
        UUID request = leave(bucket, date);
        approve(request);
        var initial = workflow.get(manager,request);
        assertTrue(initial.scheduleChanges().isEmpty());
        var days = java.util.stream.IntStream.rangeClosed(1,7)
                .mapToObj(i -> new DayForm(i,true,"10:00","19:00","12:00-13:00")).toList();
        UUID template = schedules.create(manager,new TemplateForm("REVISED","변경 일정",date,days,null,"근무조 전환",UUID.randomUUID()));
        UUID version = schedules.versions(manager,template).getFirst().id();
        schedules.assign(manager,employee.employeeId(),new AssignmentForm(version,date,employeeVersion(),"예약 전환",UUID.randomUUID()));
        var latest = workflow.get(manager,request);
        var change = latest.scheduleChanges().getFirst();
        assertEquals(date,change.leaveDate());
        assertTrue(change.original().contains("09:00"));
        assertTrue(change.current().contains("10:00"));
        assertEquals(initial.days(),latest.days());
        assertEquals(2,balance(bucket));
    }

    @Test void futureLeaveShowsAnAdjustedStandardEvenWhenTheHoursOnTheClockAreUnchanged() {
        UUID bucket = bucket(2), request = leave(bucket,date);
        approve(request);
        var pause = new WorkTimeCodeData.Break("REGULAR",java.time.LocalTime.NOON,java.time.LocalTime.of(13,0));
        var code = new WorkTimeCodeData.Command(UUID.randomUUID(),null,null,"SEL","선택",today,true,
                java.time.LocalTime.of(9,0),java.time.LocalTime.of(18,0),null,null,null,null,
                List.of(pause),"휴가 기준 변경",null,"SELECTIVE",null,null,420,"CALENDAR_MONTH");
        UUID codeId = timeCodes.save(manager,code);
        UUID version = timeCodes.catalog(manager,today).codes().stream().filter(c -> c.id().equals(codeId))
                .findFirst().orElseThrow().versions().getFirst().id();
        var week = java.util.stream.IntStream.rangeClosed(1,7).mapToObj(i -> new WeekInput(i,version)).toList();
        var group = new GroupCommand(null,"SEL","선택조",date,week,"근무조 편성",null,null,null,UUID.randomUUID());
        UUID groupId = groups.saveGroup(manager,group.confirm(groups.previewGroup(manager,group).token()));
        var assign = new AssignmentCommand(groupId,date,List.of(employee.employeeId()),"근무조 배정",List.of(),null,UUID.randomUUID());
        memberships.saveAssignments(manager,assign.confirm(memberships.previewAssignments(manager,assign).token()));
        var detail = workflow.get(manager,request);
        assertEquals("APPROVED", detail.request().status());
        assertEquals(1,balance(bucket));
        assertEquals(1,detail.scheduleChanges().size());
        assertTrue(detail.scheduleChanges().getFirst().current().contains("표준 420분"));
    }

    @Test void openingIsAnImmutableGroundedLedgerAndOwnOpeningIsBlocked() {
        UUID bucket=bucket(3);var value=workflow.buckets(employee,employee.employeeId()).getFirst();
        assertEquals(3,value.balanceDays());assertEquals(3,value.availableDays());
        assertEquals("OPENING",workflow.ledger(employee,bucket).getFirst().entryKind());
        assertStatus(403,()->workflow.openBucket(manager,new BucketForm(manager.employeeId(),today,today,today.plusDays(30),1,"합성 근거","본인 기초",UUID.randomUUID())));
        assertStatus(422,()->workflow.openBucket(manager,new BucketForm(employee.employeeId(),today,today,today.plusDays(30),-1,"합성 근거","음수",UUID.randomUUID())));
        assertStatus(422,()->workflow.openBucket(manager,new BucketForm(employee.employeeId(),today,today,today.plusDays(30),1," ","근거 없음",UUID.randomUUID())));
    }
    @Test void foreignOrdinaryCancellationCannotProbeVersionOrStatus() {
        UUID request=leave(bucket(1),date);
        assertStatus(404,()->workflow.requestCancellation(manager,request,new CancelForm(false,999L,"타인 상태 추론 차단",UUID.randomUUID())));
    }
    @Test void adjustmentsAppendRatherThanOverwriteAndCannotMakeNegativeBalance() {
        UUID bucket=bucket(2);workflow.adjust(manager,bucket,new AdjustmentForm(-1,today,0L,"합성 조정 근거","차이 정정",UUID.randomUUID()));
        assertEquals(1,balance(bucket));assertEquals(2,workflow.ledger(manager,bucket).size());
        assertStatus(422,()->workflow.adjust(manager,bucket,new AdjustmentForm(-2,today,1L,"근거","과도한 감액",UUID.randomUUID())));
        assertEquals(1,balance(bucket));
    }
    @Test void pendingLeaveDoesNotReserveAndApprovalConsumesExactlyOnce() {
        UUID bucket=bucket(1),first=leave(bucket,date),second=leave(bucket,date.plusDays(1));
        assertEquals(1,balance(bucket));assertEquals(2,workflow.buckets(employee,employee.employeeId()).getFirst().pendingDays());
        var form=new DecisionForm("APPROVE",0L,"합성 승인",UUID.randomUUID());
        assertEquals(first,workflow.decide(approver,first,form));assertEquals(first,workflow.decide(approver,first,form));
        assertEquals(0,balance(bucket));assertEquals(1,count("tna.leave_ledger","entry_kind='USE'"));
        assertStatus(422,()->workflow.decide(approver,second,new DecisionForm("APPROVE",0L,"잔여 검증",UUID.randomUUID())));
        assertEquals("PENDING",workflow.get(employee,second).request().status());
    }
    @Test void duplicatePendingDayIsBlockedAndWithdrawalAllowsANewRequest() {
        UUID bucket=bucket(3),request=leave(bucket,date);
        assertStatus(409,()->leave(bucket,date));
        workflow.withdraw(employee,request,new DecisionForm("WITHDRAW",0L,"철회 후 재신청",UUID.randomUUID()));
        assertEquals("WITHDRAWN",workflow.get(employee,request).request().status());assertNotNull(leave(bucket,date));assertEquals(3,balance(bucket));
    }
    @Test void onlyAssignedApproverCanDecideAndManagerRoleDoesNotApprove() {
        UUID request=leave(bucket(3),date);
        assertStatus(403,()->workflow.decide(manager,request,new DecisionForm("APPROVE",0L,"담당자 우회",UUID.randomUUID())));
        assertStatus(403,()->workflow.decide(replacement,request,new DecisionForm("APPROVE",0L,"미배정 승인자",UUID.randomUUID())));
        assertEquals("PENDING",workflow.get(employee,request).request().status());
    }
    @Test void reassignInvalidatesTheOldApproverAndVersion() {
        UUID request=leave(bucket(3),date);
        workflow.reassign(manager,request,new ReassignForm(replacement.employeeId(),0L,"명시적 재할당",UUID.randomUUID()));
        assertStatus(403,()->workflow.decide(approver,request,new DecisionForm("APPROVE",0L,"이전 화면",UUID.randomUUID())));
        assertStatus(409,()->workflow.decide(replacement,request,new DecisionForm("APPROVE",0L,"오래된 버전",UUID.randomUUID())));
        workflow.decide(replacement,request,new DecisionForm("APPROVE",1L,"새 할당 승인",UUID.randomUUID()));
        assertEquals("APPROVED",workflow.get(employee,request).request().status());
    }
    @Test void approverRevocationPreventsUseOfAnOldPrincipal() {
        UUID request=leave(bucket(3),date);
        db.update("UPDATE tna.role_grant SET active=false WHERE tenant_id=? AND account_id=? AND role='APPROVER'",tenant,approver.accountId());
        assertStatus(403,()->workflow.decide(approver,request,new DecisionForm("APPROVE",0L,"이전 권한",UUID.randomUUID())));
        assertEquals("PENDING",workflow.get(employee,request).request().status());
    }
    @Test void cancellationPendingAndRejectionKeepTheOriginalEffect() {
        UUID bucket=bucket(2),original=leave(bucket,date);approve(original);
        UUID cancel=workflow.requestCancellation(employee,original,new CancelForm(false,1L,"취소 요청",UUID.randomUUID()));
        assertNotNull(cancel);assertEquals(1,balance(bucket));assertEquals("EFFECTIVE",workflow.get(employee,original).request().effectStatus());
        workflow.decide(approver,cancel,new DecisionForm("REJECT",0L,"취소 반려",UUID.randomUUID()));
        assertEquals(1,balance(bucket));assertEquals("EFFECTIVE",workflow.get(employee,original).request().effectStatus());
    }
    @Test void cancellationRestoresOriginalLedgerOnceAndLeavesApprovalHistory() {
        UUID bucket=bucket(2),original=leave(bucket,date);approve(original);
        UUID cancel=workflow.requestCancellation(employee,original,new CancelForm(false,1L,"합성 취소",UUID.randomUUID()));
        var form=new DecisionForm("APPROVE",0L,"독립 취소 승인",UUID.randomUUID());
        workflow.decide(approver,cancel,form);workflow.decide(approver,cancel,form);
        assertEquals(2,balance(bucket));assertEquals("APPROVED",workflow.get(employee,original).request().status());
        assertEquals("CANCELED",workflow.get(employee,original).request().effectStatus());assertEquals(1,count("tna.leave_ledger","entry_kind='RESTORE'"));
        assertNotNull(leave(bucket,date));
    }
    @Autowired kr.tna.approval.RequestFormMapper requestForms;
    @Test void completedLeaveSubmissionCanBeRetriedAfterItsDatesHavePassed() {
        var form=new LeaveForm(bucket(2),date,date,null,"지난 신청의 재전송",UUID.randomUUID());
        UUID original=workflow.submitLeave(employee,form);
        approve(original);
        Instant nextMonth=date.plusMonths(1).atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant();
        var after=new LeaveWorkflowService(workflowMapper,businessCommands,administrativeCommands,
                workflowEmployees,workflowApprovers,clocks,Clock.fixed(nextMonth,ZoneId.of("Asia/Seoul")),requestForms);
        assertEquals(original,after.submitLeave(employee,form));
        assertStatus(422,()->after.submitLeave(employee,new LeaveForm(form.bucketId(),date,date,null,"새 소급 연차",UUID.randomUUID())));
        assertEquals(1,count("tna.leave_ledger","entry_kind='USE'"));
    }

    @Test void cancellationApprovalRechecksThatTheLeaveHasNotAlreadyStarted() {
        UUID bucket=bucket(2),original=leave(bucket,date);approve(original);
        UUID cancellation=workflow.requestCancellation(employee,original,new CancelForm(false,1L,"시작 전 일반 취소 요청",UUID.randomUUID()));
        assertEquals(1,balance(bucket));
        Instant afterStart=date.atTime(10,0).atZone(ZoneId.of("Asia/Seoul")).toInstant();
        var after=new LeaveWorkflowService(workflowMapper,businessCommands,administrativeCommands,
                workflowEmployees,workflowApprovers,clocks,Clock.fixed(afterStart,ZoneId.of("Asia/Seoul")),requestForms);
        assertStatus(422,()->after.decide(approver,cancellation,new DecisionForm("APPROVE",0L,"사용 시작 후 일반 취소 승인",UUID.randomUUID())));
        assertEquals("PENDING",workflow.get(employee,cancellation).request().status());
        assertEquals("APPROVED",workflow.get(employee,original).request().status());
        assertEquals("EFFECTIVE",workflow.get(employee,original).request().effectStatus());
        assertEquals(1,balance(bucket));assertEquals(0,count("tna.leave_ledger","entry_kind='RESTORE'"));
    }
    @Test void aBucketBoundaryIsNeverSplitOrSilentlyAllocated() {
        UUID bucket=workflow.openBucket(manager,new BucketForm(employee.employeeId(),today,today,date,3,"합성 기간 근거","기간 기초",UUID.randomUUID()));
        assertNotNull(bucket);
        assertStatus(422,()->workflow.submitLeave(employee,new LeaveForm(bucket,date,date.plusDays(1),null,"기간 넘김",UUID.randomUUID())));
        assertEquals(3,balance(bucket));
    }
    @Test void revisingTheAssignedGroupWhileLeaveIsPendingBlocksFinalApprovalWithoutLedgerOrEffect() {
        LocalDate groupStart=date.minusDays(1);
        UUID early=workTimeVersion("W09",9),late=workTimeVersion("W10",10);
        var week=java.util.stream.IntStream.rangeClosed(1,7).mapToObj(i->new WeekInput(i,early)).toList();
        var create=new GroupCommand(null,"GA","운영조",groupStart,week,"최초 편성",null,null,null,UUID.randomUUID());
        UUID group=groups.saveGroup(manager,create.confirm(groups.previewGroup(manager,create).token()));
        var assignment=new AssignmentCommand(group,groupStart,List.of(employee.employeeId()),"근무조 전환",List.of(),null,UUID.randomUUID());
        memberships.saveAssignments(manager,assignment.confirm(memberships.previewAssignments(manager,assignment).token()));
        UUID bucket=bucket(3),request=leave(bucket,date);
        var before=workflow.get(employee,request).request();
        var initialLedger=workflow.ledger(manager,bucket);
        var newWeek=week.stream().map(d->d.weekday()==date.getDayOfWeek().getValue()?new WeekInput(d.weekday(),late):d).toList();
        var edit=new GroupCommand(group,"GA","운영조",date,newWeek,"해당 요일 출근 시각 변경",0L,null,null,UUID.randomUUID());
        groups.saveGroup(manager,edit.confirm(groups.previewGroup(manager,edit).token()));

        var rejected=assertThrows(OrgException.class,()->approve(request));
        assertEquals(422,rejected.status());
        assertTrue(rejected.getMessage().contains("철회 후 다시 신청"));
        var after=workflow.get(employee,request).request();
        assertEquals("PENDING",after.status()); assertEquals(before.version(),after.version());
        assertEquals("NONE",after.effectStatus()); assertEquals(3,balance(bucket));
        assertEquals(0,count("tna.request_effect","request_id='"+request+"'"));
        assertEquals(initialLedger,workflow.ledger(manager,bucket));
    }

    private UUID workTimeVersion(String code,int startHour) {
        var command=new WorkTimeCodeData.Command(UUID.randomUUID(),null,null,code,code,today,true,
                java.time.LocalTime.of(startHour,0),java.time.LocalTime.of(startHour+9,0),null,null,null,null,
                List.of(new WorkTimeCodeData.Break("REGULAR",java.time.LocalTime.NOON,java.time.LocalTime.of(13,0))),
                "휴가 승인 검증",null);
        UUID master=timeCodes.save(manager,command);
        return timeCodes.catalog(manager,today).codes().stream().filter(c->c.id().equals(master))
                .findFirst().orElseThrow().versions().getFirst().id();
    }

    @Test void changedDayQuantityBlocksApprovalAndRetainsPending() {
        UUID bucket=bucket(3),request=leave(bucket,date);
        db.update("UPDATE tna.calendar_day SET kind='HOLIDAY' WHERE tenant_id=? AND work_date=?",tenant,date);
        assertStatus(422,()->workflow.decide(approver,request,new DecisionForm("APPROVE",0L,"달력 변경 뒤 검증",UUID.randomUUID())));
        assertEquals(3,balance(bucket));assertEquals("PENDING",workflow.get(employee,request).request().status());
    }
    @Test void sourceAndTargetSelfApprovalAreBothBlocked() {
        UUID bucket=bucket(3),request=leave(bucket,date);
        assertStatus(422,()->workflow.reassign(manager,request,new ReassignForm(employee.employeeId(),0L,"자기 지정",UUID.randomUUID())));
        var snapshot=clocks.day(employee,correctionDate);
        UUID correction=workflow.submitCorrection(manager,new CorrectionForm(employee.employeeId(),correctionDate,snapshot.inputRevision(),snapshot.sourceFingerprint(),"SET",correctionDate+"T09:00","SET",correctionDate+"T18:00",true,true,correctionDate+"T12:00/"+correctionDate+"T13:00",null,null,true,"담당자 예외 작성",UUID.randomUUID()));
        assertNotNull(correction);
        assertStatus(422,()->workflow.reassign(manager,correction,new ReassignForm(manager.employeeId(),0L,"작성자 자기 지정",UUID.randomUUID())));
    }
    @Test void pendingCorrectionChangesReviewOnlyAndWithdrawalDoesNotChangeFacts() {
        var before=clocks.day(employee,correctionDate);UUID request=correction(null);
        var pending=clocks.day(employee,correctionDate);assertEquals(before.inputRevision(),pending.inputRevision());assertEquals(before.reviewRevision()+1,pending.reviewRevision());
        workflow.withdraw(employee,request,new DecisionForm("WITHDRAW",0L,"정정 철회",UUID.randomUUID()));
        var withdrawn=clocks.day(employee,correctionDate);assertEquals(before.inputRevision(),withdrawn.inputRevision());assertEquals(pending.reviewRevision()+1,withdrawn.reviewRevision());
    }
    @Test void approvedCorrectionKeepsPriorHistoryAndBindsNewEvidenceToTheNewFactRevision() {
        UUID first=correction(null);approve(first);
        var one=clocks.day(employee,correctionDate);assertEquals(1L,one.inputRevision());
        UUID second=correction(first);approve(second);
        assertEquals("APPROVED",workflow.get(employee,first).request().status());assertEquals("SUPERSEDED",workflow.get(employee,first).request().effectStatus());
        assertEquals("EFFECTIVE",workflow.get(employee,second).request().effectStatus());
        var two=clocks.day(employee,correctionDate);assertEquals(2L,two.inputRevision());
        assertStatus(422,()->workflow.requestCancellation(employee,second,new CancelForm(false,1L,"정정 취소 금지",UUID.randomUUID())));
    }
    @Test void correctionFormReadsTheCurrentApprovedCorrectionId() {
        assertNull(workflow.currentCorrectionRequestId(employee,employee.employeeId(),correctionDate));
        UUID first=correction(null);approve(first);
        assertEquals(first,workflow.currentCorrectionRequestId(employee,employee.employeeId(),correctionDate));
        assertEquals(first,workflow.currentCorrectionRequestId(manager,employee.employeeId(),correctionDate));
        assertStatus(403,()->workflow.currentCorrectionRequestId(approver,employee.employeeId(),correctionDate));
    }
    @Test void staleCorrectionBaseAndForeignRequestAreRejectedWithoutDisclosure() {
        var before=clocks.day(employee,correctionDate);
        assertStatus(409,()->workflow.submitCorrection(employee,new CorrectionForm(null,correctionDate,before.inputRevision()+1,before.sourceFingerprint(),"SET",correctionDate+"T09:00","SET",correctionDate+"T18:00",true,true,"",null,null,false,"오래된 사실",UUID.randomUUID())));
        UUID request=leave(bucket(1),date);UUID otherTenant=UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'다른 합성 고객사')",otherTenant,"OTHER-"+otherTenant);
        var foreign=new TnaPrincipal(otherTenant,manager.accountId(),manager.employeeId(),1,manager.roles(),Instant.now());
        assertStatus(403,()->workflow.get(foreign,request));
        assertStatus(404,()->workflow.get(employee,UUID.randomUUID()));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"FULL","AM"})
    void simultaneousApprovalsCannotOverspendTheSameBucket(String part) throws Exception {
        UUID bucket=bucket(1);
        boolean half="AM".equals(part);
        if(half) approve(workflow.submitLeave(employee,new LeaveForm(bucket,date.minusDays(1),date.minusDays(1),null,"선사용",UUID.randomUUID(),"PM")));
        UUID first=workflow.submitLeave(employee,new LeaveForm(bucket,date,date,null,"첫 신청",UUID.randomUUID(),part));
        LocalDate next=date.plusDays(1);
        UUID second=workflow.submitLeave(employee,new LeaveForm(bucket,next,next,null,"두 번째 신청",UUID.randomUUID(),part));
        var start=new CountDownLatch(1);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=executor.submit(()->approveAfter(start,first));var b=executor.submit(()->approveAfter(start,second));start.countDown();
            assertEquals(1,a.get(10,TimeUnit.SECONDS)+b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(0,balance(bucket));assertEquals(half?2:1,count("tna.leave_ledger","entry_kind='USE'"));
    }
    @Test void ledgerFailureRollsBackDecisionEffectAndAuditTogether() {
        UUID bucket=bucket(1),request=leave(bucket,date);String constraint="synthetic_ledger_failure_"+tenant.toString().replace("-","");
        db.execute("ALTER TABLE tna.leave_ledger ADD CONSTRAINT "+constraint+" CHECK (entry_kind<>'USE' OR tenant_id<>'"+tenant+"'::uuid)");
        try {assertStatus(409,()->workflow.decide(approver,request,new DecisionForm("APPROVE",0L,"실패 주입",UUID.randomUUID())));}
        finally {db.execute("ALTER TABLE tna.leave_ledger DROP CONSTRAINT "+constraint);}
        assertEquals("PENDING",workflow.get(employee,request).request().status());assertEquals(1,balance(bucket));
        assertEquals(0,count("tna.request_effect","request_id='"+request+"'"));
    }
    @Test void zeroDayPrefixDoesNotBlockCancellationBeforeTheFirstChargedDay() {
        UUID bucket=bucket(2),original=leave(bucket,date);approve(original);
        db.update("UPDATE tna.approval_request SET from_date=? WHERE tenant_id=? AND id=?",today.minusDays(1),tenant,original);
        db.update("""
            INSERT INTO tna.leave_request_day(tenant_id,id,request_id,leave_date,quantity_days,schedule_version_id,calendar_version_id,zero_reason)
            SELECT tenant_id,?,request_id,?,0,schedule_version_id,calendar_version_id,'합성 비차감일'
            FROM tna.leave_request_day WHERE tenant_id=? AND request_id=? AND quantity_days=1
            """,UUID.randomUUID(),today.minusDays(1),tenant,original);
        UUID cancellation=assertDoesNotThrow(()->workflow.requestCancellation(employee,original,new CancelForm(false,1L,"첫 차감일 전 취소",UUID.randomUUID())));
        assertEquals(1,balance(bucket));
        assertDoesNotThrow(()->approve(cancellation));
        assertEquals(2,balance(bucket));
        assertEquals("CANCELED",workflow.get(employee,original).request().effectStatus());
    }
    @Test void alreadyStartedLeaveNeedsAnAdministrativeExceptionalCancellation() {
        UUID bucket=bucket(1),original=leave(bucket,date);approve(original);
        db.update("UPDATE tna.approval_request SET from_date=?,to_date=? WHERE tenant_id=? AND id=?",today.minusDays(1),today.minusDays(1),tenant,original);
        db.update("UPDATE tna.leave_request_day SET leave_date=? WHERE tenant_id=? AND request_id=?",today.minusDays(1),tenant,original);
        assertStatus(422,()->workflow.requestCancellation(employee,original,new CancelForm(false,1L,"사용 뒤 일반 취소",UUID.randomUUID())));
        UUID exceptional=workflow.requestCancellation(manager,original,new CancelForm(true,1L,"과거 사실 근거 검토",UUID.randomUUID()));
        assertNotNull(exceptional);approve(exceptional);assertEquals(1,balance(bucket));
    }

    private UUID bucket(int quantity) {UUID id=workflow.openBucket(manager,new BucketForm(employee.employeeId(),today,today,today.plusDays(30),quantity,"합성 기초 자료 참조","기초 등록",UUID.randomUUID()));assertNotNull(id);return id;}
    private UUID leave(UUID bucket,LocalDate selected) {UUID id=workflow.submitLeave(employee,new LeaveForm(bucket,selected,selected,null,"합성 종일 연차",UUID.randomUUID()));assertNotNull(id);return id;}
    private void approve(UUID request) {workflow.decide(approver,request,new DecisionForm("APPROVE",workflow.get(approver,request).request().version(),"합성 독립 승인",UUID.randomUUID()));}
    private UUID correction(UUID replaces) {
        var snapshot=clocks.day(employee,correctionDate);
        UUID id=workflow.submitCorrection(employee,new CorrectionForm(null,correctionDate,snapshot.inputRevision(),snapshot.sourceFingerprint(),"SET",correctionDate+"T09:00","SET",correctionDate+"T18:00",true,true,correctionDate+"T12:00/"+correctionDate+"T13:00",replaces,null,false,"합성 누락 정정",UUID.randomUUID()));assertNotNull(id);return id;
    }
    private double balance(UUID bucket) {return workflow.buckets(manager,employee.employeeId()).stream().filter(b->b.id().equals(bucket)).findFirst().orElseThrow().balanceDays();}
    private long employeeVersion() {return db.queryForObject("SELECT version FROM tna.employee WHERE tenant_id=? AND id=?",Long.class,tenant,employee.employeeId());}
    private int count(String table,String condition) {return db.queryForObject("SELECT count(*) FROM "+table+" WHERE tenant_id=? AND "+condition,Integer.class,tenant);}
    private int approveAfter(CountDownLatch start,UUID request) throws Exception {start.await();try{workflow.decide(approver,request,new DecisionForm("APPROVE",0L,"동시 승인",UUID.randomUUID()));return 1;}catch(OrgException error){assertEquals(422,error.status());return 0;}}
    private TnaPrincipal member(Set<String> roles) {
        UUID employeeId=UUID.randomUUID(),account=UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,'합성 휴가 사원',?)",tenant,employeeId,"E-"+employeeId,today.minusYears(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?, 'synthetic-unused-password-hash')",tenant,account,employeeId,account+"@example.test");
        for(String role:roles)db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)",tenant,account,role);
        return new TnaPrincipal(tenant,account,employeeId,1,roles,Instant.now());
    }
    private void assertStatus(int status,Runnable action) {assertEquals(status,assertThrows(OrgException.class,action::run).status());}
}
