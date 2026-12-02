package kr.tna.workspace;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.clock.ClockData.Event;
import kr.tna.workspace.WorkspaceData.DayView;
import kr.tna.workspace.WorkspaceData.HomeView;
import kr.tna.workspace.WorkspaceData.RequestItem;

/** Home needs display summaries. Detailed evidence and reasons stay on their own pages. */
public record WorkspaceHomeData(Employee employee, Today today, List<WeekDay> week,
        Long weeklyScheduledMinutes, Long weeklyConfirmedWorkMillis, int weeklyUnconfirmedDays,
        Double availableLeaveDays, long pendingRequests, List<RecentRequest> recentRequests) {
    public record Employee(String employeeName) { }
    public record DateLabel(LocalDate workDate) { }
    public record LeaveStatus(boolean effectiveLeave, String leavePart, String companyLeaveName) { }
    public record Today(DateLabel snapshot, String scheduleText, String calendarText,
            Instant inRecordedAt, Instant outRecordedAt, List<LeaveStatus> requests) { }
    public record WeekDay(DateLabel snapshot, boolean today, String scheduleText, String calendarText,
            List<LeaveStatus> requests, String attendanceLabel) { }
    public record RequestPeriod(UUID id, LocalDate fromDate, LocalDate toDate, String status, String effectStatus) { }
    public record RecentRequest(RequestPeriod request, String kindLabel) { }

    static WorkspaceHomeData from(HomeView view) {
        var day = view.today();
        var today = new Today(new DateLabel(day.snapshot().workDate()), day.scheduleText(), day.calendarText(),
                recordedAt(day, "IN"), recordedAt(day, "OUT"), effectiveLeave(day));
        var week = view.week().stream().map(item -> new WeekDay(new DateLabel(item.snapshot().workDate()), item.today(),
                item.scheduleText(), item.calendarText(), effectiveLeave(item), item.attendanceLabel())).toList();
        var recent = view.recentRequests().stream().map(item -> {
            var request = item.request();
            return new RecentRequest(new RequestPeriod(request.id(), request.fromDate(), request.toDate(),
                    request.status(), request.effectStatus()), item.kindLabel());
        }).toList();
        return new WorkspaceHomeData(new Employee(view.employee().employeeName()), today, week,
                weeklyScheduledMinutes(view.week()), view.weeklyConfirmedWorkMillis(), view.weeklyUnconfirmedDays(),
                view.availableLeaveDays(), view.pendingRequests(), recent);
    }

    private static Long weeklyScheduledMinutes(List<DayView> week) {
        long total = 0;
        for (var day : week) {
            var snapshot = day.snapshot();
            if ("NON_WORKDAY".equals(snapshot.dayKind()) || "HOLIDAY".equals(snapshot.dayKind())) continue;
            var schedule = snapshot.schedule();
            if (!"WORKDAY".equals(snapshot.dayKind()) || schedule == null) return null;
            if (!schedule.workday()) continue;
            if (schedule.selective()) {
                if (schedule.standardMinutes() == null) return null;
                total += schedule.standardMinutes();
            } else {
                if (schedule.startTime() == null || schedule.endTime() == null) return null;
                var time = Duration.between(schedule.startTime(), schedule.endTime());
                for (var pause : schedule.breaks()) {
                    time = time.minus(Duration.between(pause.startTime(), pause.endTime()));
                }
                if (time.isNegative()) return null;
                total += time.toMinutes();
            }
        }
        return total;
    }

    /** Raw clock record before corrections: the home clock buttons follow what the employee pressed. */
    private static Instant recordedAt(DayView day, String kind) {
        return day.snapshot().events().stream().filter(event -> kind.equals(event.kind()))
                .map(Event::occurredAt).findFirst().orElse(null);
    }

    private static List<LeaveStatus> effectiveLeave(DayView day) {
        return day.requests().stream().filter(RequestItem::effectiveLeave)
                .map(item -> new LeaveStatus(true, item.request().leavePart(), item.request().companyLeaveName())).toList();
    }
}
