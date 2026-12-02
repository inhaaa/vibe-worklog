package kr.tna.workspace;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import kr.tna.clock.AttendanceHistory;
import kr.tna.clock.ClockData.DaySnapshot;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.OrgException;
import kr.tna.worktime.WorktimeCalculator.Attendance;
import kr.tna.workspace.WorkspaceData.DayView;
import kr.tna.workspace.WorkspaceHomeData.LeaveStatus;
import org.springframework.stereotype.Service;

@Service
public final class WorkspaceTeamAttendance {
    public record Team(List<Entry> entries) { }
    public record Entry(String employeeName, String scheduleText, String attendanceLabel, List<LeaveStatus> requests) { }

    private final CompanyReadAccess access;
    private final WorkspaceTeamAttendanceMapper mapper;
    private final ClockService clocks;
    private final Clock clock;

    public WorkspaceTeamAttendance(CompanyReadAccess access, WorkspaceTeamAttendanceMapper mapper,
            ClockService clocks, Clock clock) {
        this.access = access;
        this.mapper = mapper;
        this.clocks = clocks;
        this.clock = clock;
    }

    public Team forHome(TnaPrincipal actor, LocalDate today) {
        if (!actor.roles().contains("EMPLOYEE")
                || !actor.roles().contains("ATTENDANCE_ADMIN") && !actor.roles().contains("COMPANY_REPRESENTATIVE")) return null;
        try {
            return access.read(actor, () -> {
                var tenant = actor.tenantId();
                var members = mapper.members(tenant, actor.employeeId(), today);
                if (members.isEmpty()) return new Team(List.of());
                var leaves = mapper.leaves(tenant, actor.employeeId(), today).stream()
                        .collect(Collectors.groupingBy(WorkspaceTeamAttendanceMapper.Leave::employeeId));
                Instant now = clock.instant();
                return new Team(members.stream().map(member -> entry(member,
                        clocks.snapshot(tenant, member.employeeId(), today),
                        leaves.getOrDefault(member.employeeId(), List.of()), today, now)).toList());
            });
        } catch (OrgException error) {
            if (error.status() == 403) return null;
            throw error;
        }
    }

    private static Entry entry(WorkspaceTeamAttendanceMapper.Member member, DaySnapshot day,
            List<WorkspaceTeamAttendanceMapper.Leave> leaves, LocalDate today, Instant now) {
        double approved = leaves.stream().mapToDouble(WorkspaceTeamAttendanceMapper.Leave::quantityDays).sum();
        var record = AttendanceHistory.row(day, today, true, approved, false, false, false, null, false,
                Attendance.NONE, now, List.of());
        String schedule = "HOLIDAY".equals(day.dayKind()) || "NON_WORKDAY".equals(day.dayKind())
                ? "휴일" : new DayView(day, List.of(), true, true, null).scheduleText();
        String label = record.attendanceLabel();
        if (label == null) {
            label = switch (record.recordStatus()) {
                case IN_PROGRESS -> "근무 중";
                case PRESENT -> "퇴근 완료";
                case MISSING, INVALID -> "확인 필요";
                case NONE -> null;
            };
        }
        return new Entry(member.employeeName(), schedule, label, leaves.stream()
                .map(leave -> new LeaveStatus(true, leave.leavePart(), leave.companyLeaveName())).toList());
    }
}
