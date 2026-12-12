package kr.tna.workspace;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import kr.tna.clock.ClockData.Confirmation;
import kr.tna.clock.ClockData.DaySnapshot;
import kr.tna.clock.ClockData.Event;
import kr.tna.org.EmployeeOverview;
import kr.tna.request.RequestData.RequestView;
import kr.tna.schedule.ScheduleData;
import kr.tna.workspace.WorkspaceData.DayView;
import kr.tna.workspace.WorkspaceData.HomeView;
import kr.tna.workspace.WorkspaceData.RequestItem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceHomeDataTest {
    @Test
    void exposesOnlyDisplayDataForHome() {
        var date = LocalDate.of(2026, 11, 6);
        var now = Instant.parse("2026-11-06T00:00:00Z");
        var employee = UUID.randomUUID();
        var event = new Event(UUID.randomUUID(), "IN", now, date);
        var confirmation = new Confirmation(UUID.randomUUID(), 1L, 1L, true, true,
                "source-fingerprint", List.of(), now);
        var schedule = new ScheduleData.Day(5, true, LocalTime.of(9, 0), LocalTime.of(18, 0),
                List.of(new ScheduleData.Break(LocalTime.NOON, LocalTime.of(13, 0))));
        var day = new DaySnapshot(employee, date, List.of(event), schedule, null, null, "WORKDAY",
                1L, 1L, confirmation, "source-fingerprint", List.of(event));
        var requestId = UUID.randomUUID();
        var request = new RequestView(requestId, employee, "가상 직원", UUID.randomUUID(), "LEAVE_DAY", "APPROVED",
                UUID.randomUUID(), "가상 승인자", null, null, now, "민감 신청 사유", null, null, null,
                date, date, false, 1L, "EFFECTIVE", 1, null, null);
        var item = new RequestItem(request, "종일 연차", "승인 유효", "green", true);
        var today = new DayView(day, List.of(item), true, true, null);
        var view = new HomeView(new EmployeeOverview("가상 직원", "가상 회사"), today, List.of(today), 0.0, 1L,
                List.of(item), 187_201_000L, 2);

        var json = JsonMapper.builder().build().valueToTree(WorkspaceHomeData.from(view));
        assertEquals(now.toString(), json.at("/today/inRecordedAt").asString());
        assertTrue(json.at("/today/outRecordedAt").isNull());
        assertTrue(json.at("/today/confirmationText").isMissingNode());
        assertTrue(json.at("/today/timeline").isMissingNode());
        assertEquals(1, json.at("/today/snapshot").size());
        assertTrue(json.at("/week/0/requests/0/effectiveLeave").asBoolean());
        assertEquals(480, json.path("weeklyScheduledMinutes").asInt(-1));
        assertEquals(187_201_000L, json.path("weeklyConfirmedWorkMillis").asLong());
        assertEquals(2, json.path("weeklyUnconfirmedDays").asInt());
        assertTrue(json.at("/week/0/timeline").isMissingNode());
        assertEquals(requestId.toString(), json.at("/recentRequests/0/request/id").asString());
        assertEquals(5, json.at("/recentRequests/0/request").size());
        assertEquals("APPROVED", json.at("/recentRequests/0/request/status").asString());
        assertEquals("EFFECTIVE", json.at("/recentRequests/0/request/effectStatus").asString());
        assertTrue(json.at("/recentRequests/0/statusLabel").isMissingNode());
        assertTrue(json.at("/recentRequests/0/tone").isMissingNode());
        assertFalse(json.toString().contains("source-fingerprint"));
        assertFalse(json.toString().contains("민감 신청 사유"));
        assertFalse(json.toString().contains(employee.toString()));
    }

    @Test
    void labelsDaysOffWithoutLosingUnassignedOrUnconfirmedStates() {
        var off = new ScheduleData.Day(6, false, null, null, List.of());
        var fixed = new ScheduleData.Day(5, true, LocalTime.of(9, 0), LocalTime.of(18, 0), List.of());
        assertEquals("휴일", plannedDay(7, off, "WORKDAY").scheduleText());
        for (String kind : List.of("NON_WORKDAY", "HOLIDAY")) {
            var day = plannedDay(6, fixed, kind);
            assertEquals("휴일", day.scheduleText());
            assertEquals("확인된 휴일", day.calendarText());
            assertEquals(kind, day.snapshot().dayKind());
        }
        assertEquals("근무 일정 미배정", plannedDay(6, null, "WORKDAY").scheduleText());
        assertEquals("캘린더 미확인", plannedDay(7, off, "UNCONFIRMED").calendarText());
    }

    @Test
    void scheduleTextSeparatesStartAndEndWithATilde() {
        var date = LocalDate.of(2026, 11, 6);
        var schedule = new ScheduleData.Day(5, true, LocalTime.of(9, 30), LocalTime.of(15, 30), List.of());
        var day = new DaySnapshot(UUID.randomUUID(), date, List.of(), schedule, null, null, "WORKDAY",
                0L, 0L, null, "fixture", List.of());
        assertEquals("09:30 ~ 15:30", new DayView(day, List.of(), true, true, null).scheduleText());
    }

    @Test
    void totalsConfirmedScheduleWithSelectiveStandardAndPreservesUnknown() {
        var selective = new ScheduleData.Day(1, true, LocalTime.of(7, 0), LocalTime.of(22, 0), List.of(),
                "SELECTIVE", null, null, 450, "ISO_WEEK");
        var fixed = new ScheduleData.Day(2, true, LocalTime.of(9, 0), LocalTime.of(17, 0),
                List.of(new ScheduleData.Break(LocalTime.NOON, LocalTime.of(12, 30))));
        var monday = plannedDay(2, selective, "WORKDAY");
        var tuesday = plannedDay(3, fixed, "WORKDAY");
        var holiday = plannedDay(4, fixed, "HOLIDAY");
        var off = plannedDay(5, null, "NON_WORKDAY");
        var home = homeWeek(List.of(monday, tuesday, holiday, off));
        assertEquals(900, home.path("weeklyScheduledMinutes").asInt(-1));
        assertTrue(home.path("weeklyConfirmedWorkMillis").isNull());
        assertEquals(0, home.path("weeklyUnconfirmedDays").asInt(-1));
        assertTrue(homeWeek(List.of(monday, plannedDay(6, null, "WORKDAY"))).path("weeklyScheduledMinutes").isNull());
        assertTrue(homeWeek(List.of(monday, plannedDay(7, fixed, "UNCONFIRMED"))).path("weeklyScheduledMinutes").isNull());
    }

    private static DayView plannedDay(int day, ScheduleData.Day schedule, String kind) {
        return new DayView(new DaySnapshot(UUID.randomUUID(), LocalDate.of(2026, 11, day), List.of(),
                schedule, null, null, kind, 0L, 0L, null, "fixture", List.of()), List.of(), false, false, null);
    }

    private static tools.jackson.databind.JsonNode homeWeek(List<DayView> days) {
        var view = new HomeView(new EmployeeOverview("가상 직원", "가상 회사"), days.getFirst(), days, null, 0L,
                List.of(), null, 0);
        return JsonMapper.builder().build().valueToTree(WorkspaceHomeData.from(view));
    }
}
