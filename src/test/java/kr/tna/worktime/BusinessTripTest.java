package kr.tna.worktime;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import kr.tna.worktime.WorktimeCalculator.*;
import org.junit.jupiter.api.Test;

/** 출장일 소정근로 인정(CALC-4, 설계 2026-11-27-outside-work-design.md §4·§7). */
class BusinessTripTest {
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final LocalDate DAY = LocalDate.of(2026, 11, 30); // 월요일
    static final long MIN = 60_000L, HOUR = 60 * MIN;
    static final AttendanceContext ENDED = new AttendanceContext(true, null);
    final WorktimeCalculator calculator = new WorktimeCalculator();

    static Instant at(int h, int m) { return DAY.atTime(h, m).atZone(SEOUL).toInstant(); }
    static Interval iv(int h1, int m1, int h2, int m2) { return new Interval(at(h1, m1), at(h2, m2)); }
    static ClockEvent in(int h, int m) { return new ClockEvent(UUID.randomUUID(), EventKind.IN, at(h, m)); }
    static ClockEvent out(int h, int m) { return new ClockEvent(UUID.randomUUID(), EventKind.OUT, at(h, m)); }
    static final Schedule NINE_TO_SIX = new Schedule(true, at(9, 0), at(18, 0), List.of(iv(12, 0, 13, 0)));

    DayResult day(List<ClockEvent> events, Confirmation confirmation, List<Interval> overtime, double leave,
                  AttendanceContext context, boolean trip) {
        return calculator.day(new DayInput(DAY, events, List.of(NINE_TO_SIX), DayKind.WORKDAY, true, 1, 0, confirmation,
                false, leave, leave, overtime, trip), context);
    }

    @Test void aTripDayWithoutRecordsCountsTheScheduledWorkWithoutAbsence() {
        var result = day(List.of(), null, List.of(), 0, ENDED, true);
        assertEquals(8 * HOUR, result.actualWorkMillis());
        assertEquals(Attendance.NONE, result.attendance());
        assertEquals(Status.CALCULATED, result.status());
        assertTrue(result.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
        assertFalse(result.reasons().contains("MISSING_CLOCK_IN"));
        assertFalse(result.reasons().contains("ABSENT"));
    }

    @Test void aSingleRecordExtendsTheScheduledWorkAndIsNotMissingTheOtherSide() {
        var result = day(List.of(in(7, 0)), null, List.of(), 0, ENDED, true);
        assertEquals(10 * HOUR, result.actualWorkMillis()); // 07~12, 13~18
        assertEquals(2 * HOUR, result.outsideScheduleMillis());
        assertFalse(result.reasons().contains("MISSING_CLOCK_OUT"));
    }

    @Test void lateRecordsAreNotJudgedAndApprovedOvertimeStillNeedsActualWork() {
        var confirmation = new Confirmation(1, 0, true, List.of(iv(12, 0, 13, 0)));
        var result = day(List.of(in(10, 0), out(21, 0)), confirmation, List.of(iv(18, 0, 21, 0)), 0, ENDED, true);
        assertEquals(11 * HOUR, result.actualWorkMillis()); // 09~12, 13~21
        assertEquals(3 * HOUR, result.approvedOvertimeMillis());
        assertEquals(Attendance.NONE, result.attendance());
        assertFalse(result.reasons().contains("LATE"));
    }

    @Test void recordsOutsideTheScheduleAreAddedWithTheGapAsBreak() {
        var result = day(List.of(in(19, 0), out(21, 0)), null, List.of(), 0, ENDED, true);
        assertEquals(10 * HOUR, result.actualWorkMillis()); // 09~12, 13~18, 19~21
        assertEquals(2 * HOUR, result.confirmedBreakMillis());
    }

    @Test void aMorningHalfDayLeaveLeavesOnlyTheAfternoonScheduled() {
        var result = day(List.of(), null, List.of(), 0.5, new AttendanceContext(true, "AM"), true);
        assertEquals(5 * HOUR, result.actualWorkMillis()); // 13~18
        assertNull(result.attendance().absence());
    }

    @Test void aSingleRecordOnAHalfDayLeaveFillsTheMissingSideFromTheWorkingHalf() {
        var pm = day(List.of(in(9, 0)), null, List.of(), 0.5, new AttendanceContext(true, "PM"), true);
        assertEquals(3 * HOUR, pm.actualWorkMillis()); // 09~12, 오후 반차는 근로가 아니다
        assertEquals(Status.CALCULATED, pm.status(), pm.reasons().toString());
        var am = day(List.of(out(18, 0)), null, List.of(), 0.5, new AttendanceContext(true, "AM"), true);
        assertEquals(5 * HOUR, am.actualWorkMillis()); // 13~18
        assertFalse(am.reasons().contains("MISSING_CLOCK_IN"), am.reasons().toString()); // 5시간 무휴게는 기존 휴게 부족 검토 그대로
    }

    @Test void anEmptyWorkingWindowGivesNoCreditAndDoesNotFail() {
        var early = new Schedule(true, at(9, 0), at(18, 0), List.of(iv(9, 0, 10, 0)));
        var result = calculator.day(new DayInput(DAY, List.of(), List.of(early), DayKind.WORKDAY, true, 1, 0, null,
                false, 0.5, 0.5, List.of(), true), new AttendanceContext(true, "PM"));
        assertNull(result.actualWorkMillis());
        assertFalse(result.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
    }

    @Test void aLoneRecordOutsideTheWindowIsAPointAndTheScheduleIsStillCounted() {
        for (var stray : List.of(out(8, 0), in(19, 0))) {
            var result = day(List.of(stray), null, List.of(), 0, ENDED, true);
            assertEquals(8 * HOUR, result.actualWorkMillis(), stray.toString());
            assertEquals(Status.CALCULATED, result.status(), stray.toString());
            assertFalse(result.reasons().contains("MISSING_CLOCK_IN") || result.reasons().contains("MISSING_CLOCK_OUT"), stray.toString());
        }
    }

    @Test void anOffScheduleRecordStillNeedsExtraWorkReview() {
        var result = day(List.of(in(7, 0)), null, List.of(), 0, ENDED, true);
        assertEquals(Status.REVIEW_REQUIRED, result.status());
        assertTrue(result.reasons().contains("EXTRA_WORK_REVIEW"));
    }

    @Test void invalidRecordsFallBackToTheExistingReview() {
        var reversed = day(List.of(in(15, 0), out(10, 0)), null, List.of(), 0, ENDED, true);
        assertNull(reversed.actualWorkMillis());
        assertTrue(reversed.reasons().contains("INVALID_CLOCK_ORDER"));
        assertFalse(reversed.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
        var duplicate = day(List.of(in(9, 0), in(9, 5)), null, List.of(), 0, ENDED, true);
        assertNull(duplicate.actualWorkMillis());
        assertTrue(duplicate.reasons().contains("DUPLICATE_CLOCK_EVENT"));
    }

    @Test void aTripOnANonWorkdayUsesRecordsOnly() {
        var rest = new Schedule(false, null, null, List.of());
        var result = calculator.day(new DayInput(DAY, List.of(), List.of(rest), DayKind.NON_WORKDAY, true, 0, 0, null,
                false, 0, 0, List.of(), true), ENDED);
        assertEquals(0L, result.actualWorkMillis());
        assertEquals(Status.NO_SCHEDULED_WORK, result.status());
        assertFalse(result.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
    }

    @Test void fieldAndRemoteWorkKeepTheAbsenceJudgement() {
        assertEquals("FULL", day(List.of(), null, List.of(), 0, ENDED, false).attendance().absence());
    }

    @Test void aPendingCorrectionStillWaitsForReview() {
        var result = calculator.day(new DayInput(DAY, List.of(), List.of(NINE_TO_SIX), DayKind.WORKDAY, true, 1, 0, null,
                true, 0, 0, List.of(), true), ENDED);
        assertNull(result.actualWorkMillis());
        assertTrue(result.reasons().contains("PENDING_CORRECTION"));
    }
}
