package kr.tna.worktime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgData.Employee;
import kr.tna.org.OrgException;
import kr.tna.worktime.MonthlyAttendanceCalculationService.Command;
import kr.tna.worktime.MonthlyAttendanceCalculationService.Selection;
import kr.tna.worktime.WorktimeService.MonthlyCounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MonthlyAttendanceCalculationServiceTest {
    private final TnaPrincipal admin = actor(Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
    private final OrgCommands commands = mock(OrgCommands.class);
    private final EmployeeAdminMapper employees = mock(EmployeeAdminMapper.class);
    private final WorktimeMapper mapper = mock(WorktimeMapper.class);
    private final WorktimeService worktime = mock(WorktimeService.class);
    private final MonthlyAttendanceCalculationService service = new MonthlyAttendanceCalculationService(commands, employees, mapper, worktime);
    private final LocalDate novStart = LocalDate.of(2026, 11, 1), novEnd = LocalDate.of(2026, 11, 30);
    private final LocalDate decStart = LocalDate.of(2026, 12, 1), today = LocalDate.of(2026, 12, 3);
    private final Employee person = employee("00042", novStart, null, true);
    private final Employee historical = employee("00043", novStart.plusDays(3), novEnd.minusDays(2), false);

    @BeforeEach
    void readCommands() {
        when(commands.today()).thenReturn(today);
        when(commands.readShared(eq(admin), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(commands.read(eq(admin), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
    }

    @Test
    void priorMonthUsesAllOverlappingEmployeesAndCurrentMonthEndsYesterday() {
        when(employees.inEmploymentDuring(admin.tenantId(), novStart, novEnd, null)).thenReturn(List.of(person, historical));
        when(employees.inEmploymentDuring(admin.tenantId(), decStart, today.minusDays(1), "00042")).thenReturn(List.of(person));
        var prior = service.preview(admin, new Selection("2026-11", "ALL", null));
        assertEquals(novStart, prior.from());
        assertEquals(novEnd, prior.through());
        assertEquals(2, prior.employeeCount());
        var current = service.preview(admin, new Selection("2026-12", "EMPLOYEE", " 00042 "));
        assertEquals(decStart, current.from());
        assertEquals(today.minusDays(1), current.through());
        assertEquals(1, current.employeeCount());
        verify(employees).inEmploymentDuring(admin.tenantId(), novStart, novEnd, null);
        verify(employees).inEmploymentDuring(admin.tenantId(), decStart, today.minusDays(1), "00042");
        verifyNoMoreInteractions(employees);
        verifyNoInteractions(worktime);
    }

    @Test
    void closedFutureAndEmptyRangesOrTargetsFailWithoutCalculating() {
        var all = new Selection("2026-12", "ALL", null);
        when(mapper.closedMonths(admin.tenantId(), novStart, novEnd)).thenReturn(List.of(novStart));
        assertEquals(409, assertThrows(OrgException.class, () ->
                service.preview(admin, new Selection("2026-11", "ALL", null))).status());
        assertEquals(422, assertThrows(OrgException.class, () ->
                service.preview(admin, new Selection("2027-01", "ALL", null))).status());
        assertEquals(422, assertThrows(OrgException.class, () -> service.preview(admin, all)).status());
        assertEquals(422, assertThrows(OrgException.class, () ->
                service.preview(admin, new Selection("2026-12", "EMPLOYEE", "0042"))).status());
        when(commands.today()).thenReturn(decStart);
        assertEquals(422, assertThrows(OrgException.class, () -> service.preview(admin, all)).status());
        assertEquals(403, assertThrows(OrgException.class, () ->
                service.preview(actor(Set.of("EMPLOYEE", "COMPANY_REPRESENTATIVE")), all)).status());
        verifyNoInteractions(worktime);
    }

    @Test
    void changedEmploymentInvalidatesThePreviewWithoutStoringResults() {
        var commandId = UUID.randomUUID();
        var auditResult = new AtomicReference<OrgCommands.Change>();
        stubAudit(commandId, auditResult);
        when(employees.inEmploymentDuring(admin.tenantId(), novStart, novEnd, null)).thenReturn(List.of(person));
        var preview = service.preview(admin, new Selection("2026-11", "ALL", null));
        when(employees.inEmploymentDuring(admin.tenantId(), novStart, novEnd, null)).thenReturn(List.of(person, historical));
        var form = new Command("2026-11", "ALL", null, preview.previewToken(), commandId);
        assertEquals(409, assertThrows(OrgException.class, () -> service.execute(admin, form)).status());
        assertNull(auditResult.get());
        verifyNoInteractions(worktime);
    }

    @Test
    void aCommandReplayReturnsTheSameReceiptWithoutWritingCurrentDaysAgain() {
        var commandId = UUID.randomUUID();
        var auditResult = new AtomicReference<OrgCommands.Change>();
        stubAudit(commandId, auditResult);
        when(employees.inEmploymentDuring(admin.tenantId(), novStart, novEnd, null)).thenReturn(List.of(person));
        when(worktime.calculateMonthly(admin, List.of(person), novStart, novEnd)).thenReturn(new MonthlyCounts(0, 30));
        var preview = service.preview(admin, new Selection("2026-11", "ALL", null));
        var form = new Command("2026-11", "ALL", null, preview.previewToken(), commandId);
        var receipt = service.execute(admin, form);
        assertEquals(0, receipt.dayCount());
        assertEquals(30, receipt.checkedDayCount());
        assertEquals(receipt, service.execute(admin, form));
        verify(worktime).calculateMonthly(admin, List.of(person), novStart, novEnd);
        verifyNoMoreInteractions(worktime);
    }

    private void stubAudit(UUID commandId, AtomicReference<OrgCommands.Change> audit) {
        when(commands.execute(eq(admin), eq(commandId), anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(call -> {
                    if (audit.get() == null) audit.set(call.<Supplier<OrgCommands.Change>>getArgument(6).get());
                    return audit.get().targetId();
                });
        when(mapper.monthEndReceipt(eq(admin.tenantId()), eq(commandId), any())).thenAnswer(call ->
                JsonMapper.builder().build().writeValueAsString(audit.get().after()));
    }

    private static TnaPrincipal actor(Set<String> roles) {
        return new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, roles, Instant.EPOCH);
    }

    private static Employee employee(String no, LocalDate from, LocalDate through, boolean active) {
        return new Employee(UUID.randomUUID(), no, "합성 사원", from, through, active, 1);
    }
}
