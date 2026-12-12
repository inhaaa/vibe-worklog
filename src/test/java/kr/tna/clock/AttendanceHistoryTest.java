package kr.tna.clock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.worktime.SelectiveSettlementReturn;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.org.OrgData.Employee;
import kr.tna.schedule.ScheduleData;
import kr.tna.worktime.WorktimeCalculator.Attendance;
import kr.tna.worktime.WorktimeMapper;
import kr.tna.worktime.WorktimeService;
import org.junit.jupiter.api.Test;

class AttendanceHistoryTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 17);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Test void inclusiveRangeUsesTheClosingDateToHandleLeapYearsAndMonthEnds() {
        var defaults = AttendanceHistory.Range.of(TODAY, null, null);
        assertEquals(LocalDate.of(2026, 11, 11), defaults.from());
        assertEquals(TODAY, defaults.to());
        var end = LocalDate.of(2024, 5, 30);
        assertEquals(LocalDate.of(2024, 2, 29), AttendanceHistory.Range.of(TODAY, LocalDate.of(2024, 2, 29), end).from());
        assertThrows(OrgException.class, () -> AttendanceHistory.Range.of(TODAY, LocalDate.of(2024, 2, 28), end));
        assertThrows(OrgException.class, () -> AttendanceHistory.Range.of(TODAY, TODAY, TODAY.minusDays(1)));
        assertEquals(TODAY, AttendanceHistory.Range.of(TODAY, TODAY, TODAY).from());
    }

    @Test void controllerReturnsTheFullRequestedPeriodThroughFutureDates() {
        var commands = mock(OrgCommands.class);
        var worktime = mock(WorktimeService.class);
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, Set.of("EMPLOYEE"), Instant.EPOCH);
        var controller = new AttendanceController(null, null, commands, worktime, new SelectiveSettlementReturn(worktime));
        when(commands.today()).thenReturn(TODAY);
        var start = LocalDate.of(2026, 12, 1);
        var end = LocalDate.of(2026, 12, 31);
        var result = controller.attendance(actor, null, "period", start, end, null, null);
        assertNull(result.getStatus());
        var period = assertInstanceOf(AttendanceHistory.Period.class, result.getModel().get("attendancePeriod"));
        assertEquals(start, period.from());
        assertEquals(end, period.to());
        assertFalse(result.getModel().containsKey("inCommand"));
        verify(worktime).attendanceHistory(actor, new AttendanceHistory.Range(TODAY, start, end));
    }

    @Test void attendancePeriodIsReturnedInAscendingWorkDateOrder() {
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, Set.of("EMPLOYEE"), Instant.EPOCH);
        var commands = mock(BusinessCommands.class);
        var employees = mock(EmployeeAdminMapper.class);
        var clocks = mock(ClockService.class);
        var worktime = new WorktimeService(mock(WorktimeMapper.class), employees, clocks, commands, null, null,
                Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL), null);
        when(commands.read(eq(actor), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(employees.attendanceEmployee(actor.tenantId(), actor.employeeId()))
                .thenReturn(new Employee(actor.employeeId(), "E001", "합성 직원", TODAY.minusYears(1), null, true, 0));
        when(clocks.snapshot(eq(actor.tenantId()), eq(actor.employeeId()), any(LocalDate.class)))
                .thenAnswer(call -> new ClockData.DaySnapshot(actor.employeeId(), call.getArgument(2), List.of(),
                        null, null, null, "UNCONFIRMED", 0, 0, null, "fixture", List.of()));
        var from = TODAY.minusDays(2);
        var dates = worktime.attendanceHistory(actor, new AttendanceHistory.Range(TODAY, from, TODAY)).stream()
                .map(AttendanceHistory.Row::workDate).toList();
        assertEquals(List.of(from, TODAY.minusDays(1), TODAY), dates);
    }

    @Test void recordsDistinguishMissingFromOngoingInvalidAndExcludedDates() {
        var past = TODAY.minusDays(1);
        assertEquals(AttendanceHistory.RecordStatus.MISSING, row(past, "WORKDAY", false, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.IN_PROGRESS, row(TODAY, "WORKDAY", false, false, "IN").recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.MISSING, row(TODAY, "WORKDAY", false, false, "OUT").recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.INVALID, row(TODAY, "WORKDAY", false, false, "IN", "IN").recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.INVALID, row(past, "WORKDAY", false, false, "OUT", "IN").recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(TODAY, "WORKDAY", false, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(past, "HOLIDAY", false, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(past, "NON_WORKDAY", false, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(past, "UNCONFIRMED", false, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(past, "WORKDAY", true, false).recordStatus());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row(past, "WORKDAY", false, true).recordStatus());
    }

    @Test void outsideEmploymentKeepsOnlyTheCalendarRow() {
        var time = TODAY.atTime(9, 0).atZone(SEOUL).toInstant();
        var events = List.of(new ClockData.Event(UUID.randomUUID(), "IN", time, TODAY));
        var schedule = new ScheduleData.Day(TODAY.getDayOfWeek().getValue(), true, LocalTime.of(9, 0), LocalTime.of(18, 0), List.of());
        var day = new ClockData.DaySnapshot(UUID.randomUUID(), TODAY, events, schedule, UUID.randomUUID(), UUID.randomUUID(),
                "WORKDAY", 0, 0, null, "fingerprint", events);
        var row = AttendanceHistory.row(day, TODAY, false, 0, true, true, false, 5L, true, Attendance.NONE, time,
                List.of(new AttendanceHistory.EffectiveLeave("FULL", null)));
        assertTrue(row.effectiveLeave().isEmpty());
        assertEquals(AttendanceHistory.ScheduleKind.OUTSIDE_EMPLOYMENT, row.scheduleKind());
        assertEquals(AttendanceHistory.RecordStatus.NONE, row.recordStatus());
        assertNull(row.inAt());
        assertNull(row.actualWorkMillis());
        assertFalse(row.pendingCorrection());
        assertFalse(row.correctionSuggested());
    }

    @Test void controllerFiltersOnTheServerAndDoesNotReadForAnInvalidRange() {
        var commands = mock(OrgCommands.class);
        var worktime = mock(WorktimeService.class);
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, Set.of("EMPLOYEE"), Instant.EPOCH);
        var controller = new AttendanceController(null, null, commands, worktime, new SelectiveSettlementReturn(worktime));
        when(commands.today()).thenReturn(TODAY);
        var past = TODAY.minusDays(1);
        var range = AttendanceHistory.Range.of(TODAY, past, TODAY);
        var missing = row(past, "WORKDAY", false, false);
        when(worktime.attendanceHistory(actor, range)).thenReturn(List.of(row(TODAY, "WORKDAY", false, false, "IN"), missing));
        var view = controller.attendance(actor, null, "period", past, TODAY, "true", null);
        assertEquals("clock/period", view.getViewName());
        var model = assertInstanceOf(AttendanceHistory.Period.class, view.getModel().get("attendancePeriod"));
        assertEquals(List.of(missing), model.rows());
        var rejected = controller.attendance(actor, null, "period", TODAY, past, null, null);
        assertEquals(422, rejected.getStatus().value());
        assertEquals(400, assertThrows(OrgException.class, () -> controller.attendance(actor, null, "period", past, null, null, null)).status());
        assertEquals(400, assertThrows(OrgException.class, () -> controller.attendance(actor, past, "period", past, TODAY, null, null)).status());
        verify(worktime).attendanceHistory(actor, range);
        verifyNoMoreInteractions(worktime);
    }

    @Test void attendanceLabelShowsTheStoredJudgementAndTodaysMissingClockIn() {
        var nine = TODAY.atTime(9, 0).atZone(SEOUL).toInstant();
        var late = row(TODAY.minusDays(1), "WORKDAY", new Attendance(420_000L, 0L, null), nine, "IN", "OUT");
        assertEquals("지각 7분", late.attendanceLabel());
        assertEquals("미출근", row(TODAY, "WORKDAY", Attendance.NONE, nine.plusSeconds(60)).attendanceLabel());
        assertNull(row(TODAY, "WORKDAY", Attendance.NONE, nine.minusSeconds(60)).attendanceLabel());
        assertNull(row(TODAY, "HOLIDAY", Attendance.NONE, nine.plusSeconds(60)).attendanceLabel());
        assertNull(row(TODAY, "WORKDAY", Attendance.NONE, nine.plusSeconds(60), "IN").attendanceLabel());
        assertNull(row(TODAY, "WORKDAY", 0.5, false, Attendance.NONE, nine.plusSeconds(60)).attendanceLabel(), "반차일은 미출근으로 보지 않는다");
    }

    @Test void futureRowsRetainTheirScheduleAndIgnoreAnyAttendanceOutcome() {
        var future = TODAY.plusDays(1);
        var now = TODAY.atTime(12, 0).atZone(SEOUL).toInstant();
        var result = row(future, "WORKDAY", 0, false, new Attendance(null, null, "FULL"), now, "OUT");
        assertEquals(AttendanceHistory.ScheduleKind.WORKDAY, result.scheduleKind());
        assertEquals(LocalTime.of(9, 0), result.startTime());
        assertEquals(AttendanceHistory.RecordStatus.NONE, result.recordStatus());
        assertEquals(AttendanceHistory.WorkStatus.ABSENT, result.workStatus());
        assertNull(result.outAt());
        assertNull(result.attendanceLabel());
        assertFalse(result.correctionSuggested());
        assertEquals(AttendanceHistory.ScheduleKind.APPROVED_LEAVE, row(future, "WORKDAY", true, false).scheduleKind());
    }

    @Test void attendanceLabelAsksForReviewOnBrokenRecordsButNotWhileTodayIsOpen() {
        var noon = TODAY.atTime(12, 0).atZone(SEOUL).toInstant();
        var past = TODAY.minusDays(1);
        assertEquals("확인 필요", row(past, "WORKDAY", Attendance.NONE, noon, "IN").attendanceLabel());
        assertEquals("확인 필요", row(past, "WORKDAY", new Attendance(0L, null, null), noon, "IN").attendanceLabel());
        assertEquals("확인 필요", row(past, "WORKDAY", Attendance.NONE, noon, "OUT", "IN").attendanceLabel());
        assertEquals("확인 필요", row(TODAY, "WORKDAY", Attendance.NONE, noon, "OUT").attendanceLabel());
        assertNull(row(TODAY, "WORKDAY", new Attendance(0L, null, null), noon, "IN").attendanceLabel());
        assertNull(row(TODAY, "WORKDAY", Attendance.NONE, noon, "IN", "IN").attendanceLabel());
        assertNull(row(past, "HOLIDAY", Attendance.NONE, noon, "IN").attendanceLabel());
    }

    private static AttendanceHistory.Row row(LocalDate date, String dayKind, boolean leave, boolean pending, String... kinds) {
        return row(date, dayKind, leave ? 1 : 0, pending, Attendance.NONE, TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), kinds);
    }

    private static AttendanceHistory.Row row(LocalDate date, String dayKind, Attendance attendance, Instant now, String... kinds) {
        return row(date, dayKind, 0, false, attendance, now, kinds);
    }

    private static AttendanceHistory.Row row(LocalDate date, String dayKind, double leaveDays, boolean pending,
            Attendance attendance, Instant now, String... kinds) {
        var time = date.atTime(9, 0).atZone(SEOUL).toInstant();
        var events = new java.util.ArrayList<ClockData.Event>();
        for (int i = 0; i < kinds.length; i++) events.add(new ClockData.Event(UUID.randomUUID(), kinds[i], time.plusSeconds(i), date));
        var schedule = new ScheduleData.Day(date.getDayOfWeek().getValue(), true, LocalTime.of(9, 0), LocalTime.of(18, 0), List.of());
        var day = new ClockData.DaySnapshot(UUID.randomUUID(), date, events, schedule, UUID.randomUUID(), UUID.randomUUID(), dayKind,
                0, 0, null, "fingerprint", events);
        return AttendanceHistory.row(day, TODAY, true, leaveDays, pending, false, false, null, false, attendance, now, List.of());
    }
}
