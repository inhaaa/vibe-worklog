package kr.tna.workspace;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.worktime.AttendanceLabel;
import kr.tna.worktime.WorktimeService;
import kr.tna.worktime.WorktimeService.DailyCompanyDay;
import kr.tna.workspace.ProfileCompanyData.EmployeeRow;
import kr.tna.workspace.ProfileCompanyData.OrganizationItem;
import org.springframework.stereotype.Service;

@Service
public final class DailyWorkManagementQueries {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int PAGE_SIZE = 50;

    public enum WorkStatus { NORMAL, EXCEPTION, IN_PROGRESS, UNCONFIRMED, NOT_JUDGED }

    public record Row(UUID employeeId, String employeeNo, String employeeName, String organizationName,
            String attendanceLabel, WorkStatus workStatus, Long actualWorkMillis, Instant effectiveIn, Instant effectiveOut) { }

    public record View(LocalDate date, LocalDate latestDate, UUID organizationId, List<OrganizationItem> options,
            String q, int page, boolean hasNext, List<Row> rows, String error) { }

    private final CompanyReadAccess company;
    private final OrgCommands administration;
    private final ProfileCompanyMapper mapper;
    private final WorktimeService worktime;
    private final Clock clock;

    public DailyWorkManagementQueries(CompanyReadAccess company, OrgCommands administration,
            ProfileCompanyMapper mapper, WorktimeService worktime, Clock clock) {
        this.company = company;
        this.administration = administration;
        this.mapper = mapper;
        this.worktime = worktime;
        this.clock = clock;
    }

    public View read(TnaPrincipal actor, String requestedDate, UUID organizationId, String q, int page) {
        if (actor == null || !actor.roles().contains("ATTENDANCE_ADMIN")) throw OrgException.forbidden();
        return company.read(actor, () -> administration.read(actor,
                () -> day(actor, requestedDate, organizationId, q == null ? "" : q.strip(), page)));
    }

    private View day(TnaPrincipal actor, String requestedDate, UUID organizationId, String q, int page) {
        var tenant = actor.tenantId();
        if (organizationId != null && !mapper.organizationExists(tenant, organizationId)) throw OrgException.notFound();
        var options = List.copyOf(mapper.organizations(tenant));
        var today = LocalDate.now(clock.withZone(SEOUL));
        LocalDate date;
        boolean validPage = page >= 0 && page <= 100_000;
        try {
            date = parseDate(requestedDate, today);
        } catch (OrgException invalid) {
            return new View(today, today, organizationId, options, q, validPage ? page : 0, false, List.of(), invalid.getMessage());
        }
        if (!validPage || q.length() > 100) {
            String message = !validPage ? "올바른 조회 페이지를 선택해 주세요." : "검색어는 100자 이내로 입력해 주세요.";
            return new View(date, today, organizationId, options, q, validPage ? page : 0, false, List.of(), message);
        }
        var found = mapper.dailyEmployees(tenant, date, organizationId, q, page * PAGE_SIZE);
        var employees = found.subList(0, Math.min(PAGE_SIZE, found.size()));
        var results = new HashMap<UUID, DailyCompanyDay>();
        if (!employees.isEmpty()) {
            var ids = employees.stream().map(EmployeeRow::id).toList();
            for (var result : worktime.companyDay(actor, ids, date)) results.put(result.day().employeeId(), result);
        }
        var rows = employees.stream().map(employee -> row(employee, results.get(employee.id()))).toList();
        return new View(date, today, organizationId, options, q, page, found.size() > PAGE_SIZE, rows, null);
    }

    private static Row row(EmployeeRow person, DailyCompanyDay data) {
        Instant in = data == null ? null : data.effectiveIn();
        Instant out = data == null ? null : data.effectiveOut();
        var result = data != null && data.day().current() ? data.day().result() : null;
        Long actual = result == null ? null : result.actualWorkMillis();
        String attendance = result == null ? null : AttendanceLabel.of(result.attendance());

        WorkStatus status;
        if (data != null && data.inProgress()) {
            status = WorkStatus.IN_PROGRESS;
            attendance = "근무 중";
        } else if ("정상".equals(attendance) && actual != null) {
            status = WorkStatus.NORMAL;
        } else if (attendance != null && !"정상".equals(attendance) && !"확인 필요".equals(attendance)) {
            status = WorkStatus.EXCEPTION;
        } else if (actual != null && attendance == null) {
            status = WorkStatus.NOT_JUDGED;
            attendance = result.reasons().contains("APPROVED_LEAVE_NO_ATTENDANCE") ? "승인 휴가"
                    : result.reasons().contains("NO_CLOCK_ON_CONFIRMED_NON_WORKDAY") ? "비근무일" : "판정 제외";
        } else {
            status = WorkStatus.UNCONFIRMED;
            attendance = "확인 전";
        }
        return new Row(person.id(), person.employeeNo(), person.employeeName(), person.organizationName(),
                attendance, status, actual, in, out);
    }

    private static LocalDate parseDate(String requested, LocalDate today) {
        if (requested == null) return today;
        if (!requested.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw OrgException.invalid("근무일을 확인해 주세요.");
        try {
            var date = LocalDate.parse(requested);
            if (date.getYear() < 1 || date.isAfter(today)) throw OrgException.invalid("오늘까지의 근무일을 선택해 주세요.");
            return date;
        } catch (DateTimeParseException invalid) {
            throw OrgException.invalid("근무일을 확인해 주세요.");
        }
    }
}
