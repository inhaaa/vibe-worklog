package kr.tna.workspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.worktime.WorktimeCalculator.Attendance;
import kr.tna.worktime.WorktimeCalculator.DayResult;
import kr.tna.worktime.WorktimeCalculator.Status;
import kr.tna.worktime.WorktimeData.DayView;
import kr.tna.worktime.WorktimeService;
import kr.tna.worktime.WorktimeService.DailyCompanyDay;
import kr.tna.workspace.DailyWorkManagementQueries.WorkStatus;
import kr.tna.workspace.ProfileCompanyData.EmployeeRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DailyWorkManagementQueriesTest {
    private final Instant now = Instant.parse("2026-12-03T16:05:00Z");
    private final LocalDate today = LocalDate.of(2026, 12, 4);
    private final TnaPrincipal admin = actor("ATTENDANCE_ADMIN");
    private final CompanyReadAccess company = mock(CompanyReadAccess.class);
    private final OrgCommands administration = mock(OrgCommands.class);
    private final ProfileCompanyMapper mapper = mock(ProfileCompanyMapper.class);
    private final WorktimeService worktime = mock(WorktimeService.class);
    private final DailyWorkManagementQueries queries = new DailyWorkManagementQueries(
            company, administration, mapper, worktime, Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void boundary() {
        when(company.read(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(administration.read(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
    }

    @Test
    void listsCompanyEmployeesAndDistinguishesCurrentJudgementsFromUnconfirmedDays() {
        var org = UUID.randomUUID();
        when(mapper.organizationExists(admin.tenantId(), org)).thenReturn(true);
        var normal = employee("E01");
        var late = employee("E02");
        var early = employee("E03");
        var absent = employee("E04");
        var inProgress = employee("E05");
        var stale = employee("E06");
        var off = employee("E07");
        var conflicting = employee("E08");
        var employees = List.of(normal, late, early, absent, inProgress, stale, off, conflicting);
        var ids = employees.stream().map(EmployeeRow::id).toList();
        when(mapper.dailyEmployees(admin.tenantId(), today, org, "김", 50)).thenReturn(employees);
        var in = Instant.parse("2026-12-04T00:00:00Z");
        var out = Instant.parse("2026-12-04T09:00:00Z");
        when(worktime.companyDay(admin, ids, today)).thenReturn(List.of(
                day(stale, false, 0L, new Attendance(null, null, "FULL"), null, null),
                day(normal, true, 28_800_000L, new Attendance(0L, 0L, null), in, out),
                day(late, true, 28_200_000L, new Attendance(600_000L, 0L, null), in.plusSeconds(600), out),
                day(early, true, 28_500_000L, new Attendance(0L, 300_000L, null), in, out.minusSeconds(300)),
                day(absent, true, 0L, new Attendance(null, null, "FULL"), null, null),
                day(inProgress, false, null, Attendance.NONE, in, null),
                day(off, true, 0L, Attendance.NONE, null, null, Status.NO_SCHEDULED_WORK, Set.of("NO_CLOCK_ON_CONFIRMED_NON_WORKDAY")),
                day(conflicting, false, null, Attendance.NONE, in, null, Status.REVIEW_REQUIRED, Set.of("DUPLICATE_CLOCK_EVENT"))));
        var view = queries.read(admin, null, org, " 김 ", 1);

        assertEquals(today, view.date());
        assertEquals("김", view.q());
        assertEquals(1, view.page());
        assertFalse(view.hasNext());
        assertEquals(ids, view.rows().stream().map(DailyWorkManagementQueries.Row::employeeId).toList());
        assertEquals(List.of(WorkStatus.NORMAL, WorkStatus.EXCEPTION, WorkStatus.EXCEPTION, WorkStatus.EXCEPTION,
                WorkStatus.IN_PROGRESS, WorkStatus.UNCONFIRMED, WorkStatus.NOT_JUDGED, WorkStatus.UNCONFIRMED),
                view.rows().stream().map(DailyWorkManagementQueries.Row::workStatus).toList());
        assertEquals(List.of("정상", "지각 10분", "조퇴 5분", "결근", "근무 중", "확인 전", "비근무일", "확인 전"),
                view.rows().stream().map(DailyWorkManagementQueries.Row::attendanceLabel).toList());
        assertEquals(28_800_000L, view.rows().getFirst().actualWorkMillis());
        assertEquals(0L, view.rows().get(3).actualWorkMillis());
        assertEquals(in, view.rows().get(4).effectiveIn());
        assertNull(view.rows().get(4).effectiveOut());
        assertNull(view.rows().get(5).actualWorkMillis());
    }

    @Test
    void rejectsNonAdminAndRestoresTodayOnInvalidFiltersWithoutLoadingEmployees() {
        assertThrows(OrgException.class, () -> queries.read(actor("COMPANY_REPRESENTATIVE"), null, null, null, 0));
        assertThrows(OrgException.class, () -> queries.read(actor(null), null, null, null, 0));
        verifyNoInteractions(company, administration, mapper, worktime);
        assertEquals(today, queries.read(admin, "2026-02-30", null, null, 0).date());
        assertNotNull(queries.read(admin, "2026-12-05", null, null, 0).error());
        assertNotNull(queries.read(admin, null, null, "한".repeat(101), 0).error());
        assertNotNull(queries.read(admin, null, null, "", -1).error());
        verify(mapper, never()).dailyEmployees(any(), any(), any(), anyString(), anyInt());
        verifyNoInteractions(worktime);
    }

    @Test
    void readsOnlyVisibleFiftyEmployeesAndUsesExtraRowForNextPage() {
        var rows = java.util.stream.IntStream.range(0, 51).mapToObj(index -> employee("E" + index)).toList();
        var ids = rows.subList(0, 50).stream().map(EmployeeRow::id).toList();
        when(mapper.dailyEmployees(admin.tenantId(), today, null, "", 0)).thenReturn(rows);
        var view = queries.read(admin, null, null, "", 0);
        assertTrue(view.hasNext());
        assertEquals(ids, view.rows().stream().map(DailyWorkManagementQueries.Row::employeeId).toList());
        verify(worktime).companyDay(admin, ids, today);
    }

    private TnaPrincipal actor(String role) {
        return new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                role == null ? Set.of("EMPLOYEE") : Set.of("EMPLOYEE", role), now);
    }

    private static EmployeeRow employee(String number) {
        return new EmployeeRow(UUID.randomUUID(), number, "합성 사원", "당시 조직", "WORKING");
    }

    private DailyCompanyDay day(EmployeeRow employee, boolean current, Long actual, Attendance attendance, Instant in, Instant out) {
        return day(employee, current, actual, attendance, in, out, Status.CALCULATED, Set.of());
    }

    private DailyCompanyDay day(EmployeeRow employee, boolean current, Long actual, Attendance attendance, Instant in, Instant out,
            Status status, Set<String> reasons) {
        var result = new DayResult(today, status, 28_800_000L, null, actual, null, null, null, null, null,
                null, 0, 0L, 0, 0, reasons, attendance);
        var view = new DayView(null, null, employee.id(), employee.employeeNo(), employee.employeeName(), today,
                0, "CALC-4", null, null, current, result, false, 0, 0L, true);
        return new DailyCompanyDay(view, in, out, in != null && out == null && reasons.isEmpty());
    }
}
