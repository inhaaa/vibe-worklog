package kr.tna.workspace;

import kr.tna.request.RequestScope;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.OrgException;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.worktime.AttendanceLabel;
import kr.tna.worktime.WorktimeData.CompanyTotals;
import kr.tna.worktime.WorktimeService;
import kr.tna.workspace.ProfileCompanyData.*;
import org.springframework.stereotype.Service;

@Service
public final class ProfileCompanyQueries {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final BusinessCommands personal;
    private final CompanyReadAccess company;
    private final ProfileCompanyMapper mapper;
    private final WorktimeService worktime;
    private final Clock clock;
    private final LeaveWorkflowService workflow;

    public ProfileCompanyQueries(BusinessCommands personal, CompanyReadAccess company, ProfileCompanyMapper mapper,
            WorktimeService worktime, Clock clock,LeaveWorkflowService workflow) {
        this.personal = personal;
        this.company = company;
        this.mapper = mapper;
        this.worktime = worktime;
        this.clock = clock;
        this.workflow = workflow;
    }

    public ProfileView profile(TnaPrincipal actor) {
        return personal.read(actor, () -> {
            mapper.lock(actor.tenantId());
            return personal.read(actor, () -> {
                var row = mapper.profile(actor.tenantId(), actor.accountId(), actor.employeeId(), today());
                if (row == null) throw OrgException.notFound();
                var approval = workflow.approvalPreview(actor);
                return new ProfileView(row.employeeNo(), row.employeeName(), row.companyName(), row.email(),
                        row.joinedOn(), row.leftOn(), row.organizationName(), row.scheduleName(), approval.approverName(),
                        approval.eligible(), List.copyOf(mapper.roles(actor.tenantId(), actor.accountId())), clock.instant(),
                        row.organizationHeadName(), row.organizationHeadEligible(), row.organizationHeadApproverEligible(),approval);
            });
        });
    }

    CompanyAttendancePage attendance(TnaPrincipal actor, YearMonth requestedMonth, UUID organizationId,
            UUID employeeId, int page, String q) {
        int offset = offset(page);
        String query = q == null ? "" : q.strip();
        if (query.length() > 100) throw OrgException.invalid("검색어는 100자 이내로 입력해 주세요.");
        return company.read(actor, () -> {
            LocalDate today = today();
            YearMonth month = requestedMonth == null ? YearMonth.from(today) : requestedMonth;
            year(month.getYear());
            requireOrganization(actor.tenantId(), organizationId);
            var found = mapper.employees(actor.tenantId(), today, organizationId, query, offset);
            var rows = found.subList(0, Math.min(50, found.size()));
            var selected = employeeId == null ? (rows.isEmpty() ? null : rows.getFirst())
                    : mapper.employee(actor.tenantId(), today, organizationId, employeeId);
            if (employeeId != null && selected == null) throw OrgException.notFound();
            boolean canViewCheckout = actor.roles().contains("ATTENDANCE_ADMIN")
                    && mapper.roles(actor.tenantId(), actor.accountId()).contains("ATTENDANCE_ADMIN");
            UUID selectedId = selected == null ? null : selected.id();
            var ids = new LinkedHashSet<UUID>();
            for (var row : rows) ids.add(row.id());
            if (selectedId != null) ids.add(selectedId);
            var overview = worktime.companyMonth(actor, List.copyOf(ids), selectedId, month);
            var employees = rows.stream().map(row -> employeeItem(row, overview.totals().get(row.id()))).toList();
            var selectedEmployee = selected == null ? null : employeeItem(selected, overview.totals().get(selectedId));
            var days = overview.days().stream().map(row -> {
                var day = row.day();
                return new AttendanceDay(day.workDate(), day.current() ? day.result().scheduledMillis() : null,
                        day.current() ? day.result().actualWorkMillis() : null,
                        day.employed() ? day.approvedLeaveDays() : null, day.employed() ? day.approvedPaidLeaveMillis() : null,
                        day.current() ? day.result().status().name() : "REVIEW_REQUIRED", day.current(),
                        day.current() ? AttendanceLabel.of(day.result().attendance()) : null,
                        canViewCheckout ? row.effectiveIn() : null, canViewCheckout ? row.effectiveOut() : null);
            }).toList();
            var attendance = new CompanyAttendance(month, clock.instant(), organizationId, selectedId,
                    query, page, found.size() > 50, List.copyOf(mapper.organizations(actor.tenantId())), employees, selectedEmployee, days);
            return new CompanyAttendancePage(attendance, canViewCheckout);
        });
    }

    private static EmployeeItem employeeItem(EmployeeRow row, CompanyTotals totals) {
        var time = totals == null ? new CompanyTotals(null, null, null) : totals;
        return new EmployeeItem(row.id(), row.employeeNo(), row.employeeName(), row.organizationName(), row.employmentStatus(),
                time.scheduledMillis(), time.confirmedWorkMillis(), time.remainingMillis());
    }

    public CompanyRequests requests(TnaPrincipal actor, Integer requestedYear, UUID organizationId,
            String requestedStatus, int page, RequestScope scope) {
        int offset = offset(page);
        String status = requestedStatus == null ? "" : requestedStatus.strip();
        if (!Set.of("", "PENDING", "APPROVED", "REJECTED", "WITHDRAWN").contains(status)) {
            throw OrgException.invalid("신청 상태를 확인해 주세요.");
        }
        return company.read(actor, () -> {
            LocalDate today = today();
            int selectedYear = requestedYear == null ? today.getYear() : requestedYear;
            year(selectedYear);
            requireOrganization(actor.tenantId(), organizationId);
            var found = mapper.requests(actor.tenantId(), today, organizationId, status,
                    LocalDate.of(selectedYear, 1, 1), LocalDate.of(selectedYear, 12, 31), offset, scope == null ? "" : scope.name());
            return new CompanyRequests(selectedYear, clock.instant(), organizationId, status, page, found.size() > 50, scope,
                    List.copyOf(mapper.organizations(actor.tenantId())), List.copyOf(found.subList(0, Math.min(50, found.size()))));
        });
    }

    private void requireOrganization(UUID tenantId, UUID id) {
        if (id != null && !mapper.organizationExists(tenantId, id)) throw OrgException.notFound();
    }

    private static int offset(int page) {
        if (page < 0 || page > 100_000) throw OrgException.invalid("올바른 조회 페이지를 선택해 주세요.");
        return page * 50;
    }

    private static void year(int value) {
        if (value < 1 || value > 9999) throw OrgException.invalid("1~9999년의 조회 기간을 선택해 주세요.");
    }

    private LocalDate today() { return LocalDate.now(clock.withZone(SEOUL)); }
}
