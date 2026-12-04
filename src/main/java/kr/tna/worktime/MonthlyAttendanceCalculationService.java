package kr.tna.worktime;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgData.Employee;
import kr.tna.org.OrgException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public final class MonthlyAttendanceCalculationService {
    public record Selection(String month, String scope, String employeeNo) { }
    public record Preview(String month, LocalDate from, LocalDate through, int employeeCount, String previewToken) { }
    public record Command(String month, String scope, String employeeNo, String previewToken, UUID commandId) { }
    public record Receipt(UUID batchId, String month, LocalDate from, LocalDate through, int employeeCount,
                          int dayCount, int checkedDayCount) { }
    private record Target(Preview preview, List<Employee> people) { }

    private static final String ACTION = "ATTENDANCE_MONTHLY_CALCULATE";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final OrgCommands administration;
    private final EmployeeAdminMapper employees;
    private final WorktimeMapper mapper;
    private final WorktimeService worktime;

    public MonthlyAttendanceCalculationService(OrgCommands administration, EmployeeAdminMapper employees,
            WorktimeMapper mapper, WorktimeService worktime) {
        this.administration = administration;
        this.employees = employees;
        this.mapper = mapper;
        this.worktime = worktime;
    }

    public Preview preview(TnaPrincipal actor, Selection selection) {
        var normalized = checkedSelection(actor, selection);
        return administration.readShared(actor, () -> target(actor, normalized).preview());
    }

    public Receipt execute(TnaPrincipal actor, Command command) {
        var selection = checkedSelection(actor, command == null ? null : new Selection(command.month(), command.scope(), command.employeeNo()));
        String token = OrgCommands.requiredText(command.previewToken(), 128, "미리보기 식별값");
        String hash = OrgCommands.fingerprint(ACTION, selection.month(), selection.scope(), selection.employeeNo(), token);
        UUID batchId = administration.execute(actor, command.commandId(), ACTION, "CALCULATION_BATCH", hash, "월 근태·근무집계", () -> {
            var target = target(actor, selection);
            var preview = target.preview();
            if (!token.equals(preview.previewToken())) {
                throw OrgException.conflict("대상 사원 또는 집계 기간이 변경됐습니다. 다시 미리보기해 주세요.");
            }
            var counts = worktime.calculateMonthly(actor, target.people(), preview.from(), preview.through());
            var result = new Receipt(UUID.randomUUID(), preview.month(), preview.from(), preview.through(), preview.employeeCount(),
                    counts.dayCount(), counts.checkedDayCount());
            return new OrgCommands.Change(result.batchId(), null, result);
        });
        return administration.read(actor, () -> {
            String saved = mapper.monthEndReceipt(actor.tenantId(), command.commandId(), batchId);
            if (saved == null) throw new OrgException(503, "집계 결과를 확인할 수 없습니다. 같은 명령으로 다시 확인해 주세요.");
            return JSON.readValue(saved, Receipt.class);
        });
    }

    private static Selection checkedSelection(TnaPrincipal actor, Selection form) {
        if (actor == null || !actor.roles().contains("ATTENDANCE_ADMIN")) throw OrgException.forbidden();
        if (form == null || !"ALL".equals(form.scope()) && !"EMPLOYEE".equals(form.scope())) {
            throw OrgException.invalid("집계 대상을 선택해 주세요.");
        }
        var month = AttendanceMonthCloseService.month(form.month());
        if ("ALL".equals(form.scope())) {
            if (form.employeeNo() != null && !form.employeeNo().isBlank()) {
                throw OrgException.invalid("회사 전체 집계에는 사번을 입력하지 않습니다.");
            }
            return new Selection(month.toString(), form.scope(), null);
        }
        return new Selection(month.toString(), form.scope(), OrgCommands.requiredText(form.employeeNo(), 40, "사번"));
    }

    private Target target(TnaPrincipal actor, Selection selection) {
        var month = YearMonth.parse(selection.month());
        LocalDate today = administration.today();
        var current = YearMonth.from(today);
        if (month.isAfter(current)) throw OrgException.invalid("미래 월은 집계할 수 없습니다.");
        LocalDate from = month.atDay(1);
        LocalDate through = month.equals(current) ? today.minusDays(1) : month.atEndOfMonth();
        if (through.isBefore(from)) throw OrgException.invalid("선택한 월에 집계할 지난 근무일이 없습니다.");
        if (mapper.closedMonths(actor.tenantId(), from, through).contains(from)) throw ClosedAttendanceMonths.closedMonth(from);
        var people = employees.inEmploymentDuring(actor.tenantId(), from, through, selection.employeeNo());
        if (people.isEmpty()) throw OrgException.invalid("선택한 기간에 해당하는 재직 사원이 없습니다.");
        var members = people.stream().map(person -> OrgCommands.fingerprint(person.id(), person.joinedOn(), person.leftOn())).toList();
        var token = OrgCommands.fingerprint(ACTION, actor.tenantId(), actor.accountId(), selection.month(), selection.scope(),
                selection.employeeNo(), from, through, members);
        return new Target(new Preview(selection.month(), from, through, people.size(), token), people);
    }

}
