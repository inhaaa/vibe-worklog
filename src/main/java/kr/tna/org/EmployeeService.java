package kr.tna.org;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgCommands.Change;
import kr.tna.org.OrgData.Assignment;
import kr.tna.org.OrgData.AssignmentForm;
import kr.tna.org.OrgData.Employee;
import kr.tna.org.OrgData.EmployeeForm;
import org.springframework.stereotype.Service;

import static kr.tna.org.OrgCommands.*;

@Service
public final class EmployeeService {
    private final EmployeeAdminMapper mapper;
    private final OrgCommands commands;
    private final PublicDemoIdentityGuard identityGuard;
    private final EmployeeOnboardingMapper onboarding;
    private final AccountProvisioning provisioning;

    public EmployeeService(EmployeeAdminMapper mapper, OrgCommands commands, PublicDemoIdentityGuard identityGuard,
            EmployeeOnboardingMapper onboarding, AccountProvisioning provisioning) {
        this.provisioning = provisioning;
        this.mapper = mapper;
        this.commands = commands;
        this.identityGuard = identityGuard;
        this.onboarding = onboarding;
    }

    public List<Employee> list(TnaPrincipal actor, String query, int page) {
        return list(actor, query, page, null);
    }

    public List<Employee> listOtherEmployees(TnaPrincipal actor, String query, int page) {
        return list(actor, query, page, actor.employeeId());
    }

    private List<Employee> list(TnaPrincipal actor, String query, int page, UUID excludedEmployee) {
        int offset = offset(page);
        String normalized = query == null || query.isBlank() ? "" : requiredText(query, 120, "검색어");
        String search = "%" + normalized.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return commands.read(actor, () -> mapper.list(actor.tenantId(), search, offset, excludedEmployee));
    }

    public record PersonnelSearch(List<PersonnelMatch> rows, int page, boolean hasNext) { }
    public record PersonnelMatch(UUID employeeId, String employeeNo, String employeeName, String organizationName, String status) { }

    PersonnelSearch searchPersonnel(TnaPrincipal actor, String query, int page) {
        int offset = offset(page);
        String normalized = query == null || query.isBlank() ? "" : requiredText(query, 120, "검색어");
        String prefix = normalized.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return commands.readShared(actor, () -> {
            LocalDate today = commands.today();
            var rows = mapper.personnelMatches(actor.tenantId(), "%" + prefix, prefix, offset);
            var visible = rows.stream().limit(50).toList();
            if (visible.isEmpty()) return new PersonnelSearch(List.of(), page, false);
            var ids = visible.stream().map(Employee::id).toList();
            Map<UUID, String> names = new HashMap<>(), statuses = new HashMap<>();
            mapper.currentOrganizations(actor.tenantId(), ids, today)
                    .forEach(assignment -> names.put(assignment.employeeId(), assignment.organizationName()));
            mapper.personnelBasics(actor.tenantId(), ids, today)
                    .forEach(person -> statuses.put(person.employeeId(), person.employmentStatus()));
            return new PersonnelSearch(visible.stream().map(employee -> new PersonnelMatch(employee.id(),
                    employee.employeeNo(), employee.displayName(), names.get(employee.id()),
                    searchStatus(employee, today, statuses.get(employee.id())))).toList(), page, rows.size() > 50);
        });
    }

    private static String searchStatus(Employee employee, LocalDate today, String status) {
        if (employee.leftOn() != null && employee.leftOn().isBefore(today)) return "LEFT";
        if (!employee.active()) return "INACTIVE";
        if (employee.joinedOn().isAfter(today)) return "PRE_JOINING";
        return Objects.requireNonNullElse(status, "UNKNOWN");
    }

    public OrgData.EmployeeDirectory directory(TnaPrincipal actor, String query, int page,
            UUID organizationId, String status, UUID selectedId) {
        int offset = offset(page);
        String normalized = query == null || query.isBlank() ? "" : requiredText(query, 120, "검색어");
        String search = "%" + normalized.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        if (!Set.of("all", "active", "inactive").contains(status)) {
            throw new OrgException(400, "활성 상태 필터를 확인해 주세요.");
        }
        return commands.read(actor, () -> {
            if (organizationId != null && mapper.organizationActive(actor.tenantId(), organizationId) == null) {
                throw OrgException.notFound();
            }
            if (selectedId != null) requireEmployee(actor.tenantId(), selectedId);
            LocalDate today = commands.today();
            var result = mapper.directory(actor.tenantId(), search, offset, organizationId, status, today);
            var visible = result.stream().limit(50).toList();
            Employee selected = selectedId == null ? (visible.isEmpty() ? null : visible.getFirst())
                    : visible.stream().filter(employee -> employee.id().equals(selectedId)).findFirst()
                            .orElseThrow(OrgException::notFound);
            Map<UUID, String> names = new HashMap<>();
            if (!visible.isEmpty()) {
                for (var assignment : mapper.currentOrganizations(actor.tenantId(),
                        visible.stream().map(Employee::id).toList(), today)) {
                    names.put(assignment.employeeId(), assignment.organizationName());
                }
            }
            return new OrgData.EmployeeDirectory(visible, Map.copyOf(names), selected, result.size() > 50);
        });
    }

    public List<Employee> options(TnaPrincipal actor) {
        return commands.read(actor, () -> mapper.options(actor.tenantId()));
    }

    public Employee get(TnaPrincipal actor, UUID id) {
        return commands.read(actor, () -> requireEmployee(actor.tenantId(), id));
    }

    public UUID create(TnaPrincipal actor, EmployeeForm form) {
        var values = normalize(form, true);
        String reason = requiredText(form.reason(), 500, "변경 사유");
        String action = "EMPLOYEE_CREATE";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE",
                fingerprint(action, values.employeeNo(), values.displayName(), values.joinedOn(),
                        values.leftOn(), values.active(), form.expectedVersion(), reason), reason, () -> {
                    mapper.requireOpen(actor.tenantId(), values.joinedOn(), values.leftOn());
                    String number = values.employeeNo() == null
                            ? EmployeeNumbers.next(values.joinedOn(), mapper.employeeNumbers(actor.tenantId())) : values.employeeNo();
                    if (values.employeeNo() != null && onboarding.numberReserved(actor.tenantId(), number)) {
                        throw OrgException.conflict("발령 대기 중인 사번은 사용할 수 없습니다.");
                    }
                    var employee = new Employee(UUID.randomUUID(), number, values.displayName(),
                            values.joinedOn(), values.leftOn(), values.active(), 0);
                    mapper.insert(actor.tenantId(), employee, actor.accountId());
                    if (!identityGuard.publicDemo()) {
                        provisioning.provision(actor.tenantId(), employee.id(), employee.joinedOn());
                    }
                    return new Change(employee.id(), null, employee);
                });
    }

    public UUID update(TnaPrincipal actor, UUID id, EmployeeForm form) {
        identityGuard.requireMutable(actor, id);
        var values = normalize(form, false);
        String reason = requiredText(form.reason(), 500, "변경 사유");
        String action = "EMPLOYEE_UPDATE";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE",
                fingerprint(action, id, values.employeeNo(), values.displayName(), values.joinedOn(),
                        values.leftOn(), values.active(), form.expectedVersion(), reason), reason, () -> {
                    Employee before = requireEmployee(actor.tenantId(), id);
                    checkVersion(form.expectedVersion(), before.version());
                    if (!before.employeeNo().equals(values.employeeNo())) {
                        throw OrgException.invalid("사번은 등록 후 변경할 수 없습니다.");
                    }
                    return new Change(id, before, applyUpdate(actor, before, values));
                });
    }

    boolean joinedOnLocked(TnaPrincipal actor, UUID id) {
        return onboarding.isConfirmedEmployee(actor.tenantId(), id);
    }

    Employee saveBasic(TnaPrincipal actor, Employee before, String name, LocalDate joinedOn, LocalDate leftOn) {
        var values = normalize(new EmployeeForm(before.employeeNo(), name, joinedOn, leftOn, before.active(),
                null, null, null), false);
        if (before.displayName().equals(values.displayName()) && before.joinedOn().equals(values.joinedOn())
                && Objects.equals(before.leftOn(), values.leftOn())) {
            return before;
        }
        return applyUpdate(actor, before, values);
    }

    private Employee applyUpdate(TnaPrincipal actor, Employee before, EmployeeValues values) {
        UUID id = before.id();
        requireOpenEmployment(mapper, actor.tenantId(), before, values.joinedOn(), values.leftOn());
        if (!before.joinedOn().equals(values.joinedOn()) && joinedOnLocked(actor, id)) {
            throw OrgException.invalid("최초 발령이 확정된 사원의 입사일은 변경할 수 없습니다.");
        }
        boolean employmentChanged = before.active() != values.active() || !before.joinedOn().equals(values.joinedOn())
                || !Objects.equals(before.leftOn(), values.leftOn());
        LocalDate today = commands.today();
        boolean possibleRemoval = !values.active() || values.leftOn() != null || values.joinedOn().isAfter(today);
        if (employmentChanged && possibleRemoval && mapper.isEffectiveAdmin(actor.tenantId(), id, today)
                && !mapper.hasOtherPermanentAdmin(actor.tenantId(), id, today)) {
            throw OrgException.invalid("다른 재직 중인 활성 담당자를 지정한 뒤 재직 상태를 변경해 주세요.");
        }
        var after = new Employee(id, before.employeeNo(), values.displayName(), values.joinedOn(),
                values.leftOn(), values.active(), before.version() + 1);
        requireChanged(mapper.update(actor.tenantId(), after, before.version(), actor.accountId()));
        if (employmentChanged) mapper.revokeSessions(actor.tenantId(), id);
        return after;
    }

    static void requireOpenEmployment(EmployeeAdminMapper mapper, UUID tenant, Employee before, LocalDate joined, LocalDate left) {
        if (before == null) {
            mapper.requireOpen(tenant, joined, left);
            return;
        }
        if (before.joinedOn().equals(joined) && Objects.equals(before.leftOn(), left)) return;
        if (!Objects.equals(before.leftOn(), left)) {
            LocalDate beforeMonth = before.leftOn() == null ? null : before.leftOn().withDayOfMonth(1);
            LocalDate afterMonth = left == null ? null : left.withDayOfMonth(1);
            LocalDate published = mapper.publishedPayrollMonth(tenant, beforeMonth, afterMonth);
            if (published != null) {
                throw OrgException.conflict(YearMonth.from(published)
                        + " 급여 인계가 발행되었습니다. 월 마감을 재개한 뒤 마지막 재직일을 변경해 주세요.");
            }
        }
        LocalDate excluded = mapper.firstNewlyExcludedFollowUp(tenant, before, joined, left);
        if (excluded != null) {
            throw OrgException.conflict(excluded + " 근무일의 퇴근 보완 요청을 먼저 처리한 뒤 재직 기간을 변경해 주세요.");
        }
        LocalDate start = before.joinedOn().isBefore(joined) ? before.joinedOn() : joined;
        LocalDate end = null;
        if (before.leftOn() != null && left != null) end = before.leftOn().isAfter(left) ? before.leftOn() : left;
        for (LocalDate closed : mapper.closedMonths(tenant, start, end)) {
            var month = YearMonth.from(closed);
            if (!Objects.equals(inMonth(month, before.joinedOn(), before.leftOn()), inMonth(month, joined, left))) {
                throw OrgException.conflict(month + " 근태가 마감되었습니다. 월 마감을 재개한 뒤 재직 기간을 변경해 주세요.");
            }
        }
    }

    private record EmploymentPeriod(LocalDate first, LocalDate last) { }

    private static EmploymentPeriod inMonth(YearMonth month, LocalDate joined, LocalDate left) {
        LocalDate first = joined.isAfter(month.atDay(1)) ? joined : month.atDay(1);
        LocalDate last = left != null && left.isBefore(month.atEndOfMonth()) ? left : month.atEndOfMonth();
        return last.isBefore(first) ? null : new EmploymentPeriod(first, last);
    }

    public List<Assignment> assignments(TnaPrincipal actor, UUID employeeId) {
        return commands.read(actor, () -> {
            requireEmployee(actor.tenantId(), employeeId);
            return mapper.assignments(actor.tenantId(), employeeId);
        });
    }

    public UUID assign(TnaPrincipal actor, UUID employeeId, AssignmentForm form) {
        identityGuard.requireMutable(actor, employeeId);
        requireAssignmentFields(form);
        String reason = requiredText(form.reason(), 500, "변경 사유");
        String action = "EMPLOYEE_ASSIGN";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE",
                fingerprint(action, employeeId, form.organizationId(), form.validFrom(), form.expectedVersion(), reason),
                reason, () -> {
                    Employee employee = requireEmployee(actor.tenantId(), employeeId);
                    AssignmentChange change = applyAssignment(actor, employee, form, reason);
                    return new Change(employeeId, new AssignmentState(employee.version(), change.previous(), null),
                            new AssignmentState(employee.version() + 1, change.closed(), change.added()));
                });
    }

    AssignmentChange applyAssignment(TnaPrincipal actor, Employee employee, AssignmentForm form, String reason) {
        UUID tenant = actor.tenantId(), employeeId = employee.id();
        checkVersion(form.expectedVersion(), employee.version());
        LocalDate start = form.validFrom();
        validateAssignment(tenant, employee, form);
        List<Assignment> history = mapper.assignments(tenant, employeeId);
        Assignment previous = history.isEmpty() ? null : history.getFirst();
        if (previous != null && (!start.isAfter(previous.validFrom())
                || previous.validTo() != null && start.isBefore(previous.validTo()))) {
            throw OrgException.invalid("마지막 소속 시작일보다 늦은 적용일을 입력해 주세요.");
        }
        if (previous != null && previous.validTo() == null) {
            requireChanged(mapper.closeAssignment(tenant, previous.id(), start,
                    previous.version(), actor.accountId()));
        }
        mapper.insertAssignment(tenant, UUID.randomUUID(), employeeId, form.organizationId(),
                start, reason, actor.accountId());
        requireChanged(mapper.advanceVersion(tenant, employeeId, employee.version(), actor.accountId()));
        Assignment after = mapper.assignments(tenant, employeeId).getFirst();
        Assignment closed = previous != null && previous.validTo() == null
                ? new Assignment(previous.id(), employeeId, previous.organizationId(), previous.organizationName(),
                        previous.validFrom(), start, previous.reason(), previous.version() + 1)
                : previous;
        return new AssignmentChange(previous, closed, after);
    }

    record AssignmentChange(Assignment previous, Assignment closed, Assignment added) { }

    UUID reviseAssignment(TnaPrincipal actor, UUID employeeId, UUID recordId, AssignmentForm form, boolean deleted) {
        identityGuard.requireMutable(actor, employeeId);
        if (!deleted) requireAssignmentFields(form);
        String reason = requiredText(form.reason(), 500, "변경 사유");
        String action = deleted ? "EMPLOYEE_ASSIGN_CANCEL" : "EMPLOYEE_ASSIGN_REPLACE";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE",
                fingerprint(action, employeeId, recordId, form.organizationId(), form.validFrom(),
                        form.expectedVersion(), reason),
                reason, () -> {
                    UUID tenant = actor.tenantId();
                    Employee employee = requireEmployee(tenant, employeeId);
                    checkVersion(form.expectedVersion(), employee.version());
                    List<Assignment> history = mapper.assignments(tenant, employeeId);
                    Assignment current = history.stream().filter(item -> item.id().equals(recordId)).findFirst()
                            .orElseThrow(OrgException::notFound);
                    if (!history.getFirst().id().equals(recordId) || current.validTo() != null
                            || !current.validFrom().isAfter(commands.today())
                            || onboarding.isInitialAssignment(tenant, employeeId, recordId)) {
                        throw OrgException.invalid("가장 마지막에 예정된 발령만 변경하거나 삭제할 수 있습니다.");
                    }
                    Assignment previous = history.size() < 2 ? null : history.get(1);
                    boolean continuous = previous != null && current.validFrom().equals(previous.validTo());
                    LocalDate start = form.validFrom();
                    if (!deleted) {
                        validateAssignment(tenant, employee, form);
                        if (previous != null && (!start.isAfter(previous.validFrom())
                                || !continuous && previous.validTo() != null && start.isBefore(previous.validTo()))) {
                            throw OrgException.invalid("이전 발령 기간과 겹치지 않는 적용일을 입력해 주세요.");
                        }
                    }

                    requireChanged(mapper.closeAssignment(tenant, current.id(), current.validFrom(), current.version(), actor.accountId()));
                    if (continuous) {
                        requireChanged(mapper.reviseAssignmentEnd(tenant, employeeId, previous.id(), current.validFrom(),
                                start, previous.version(), actor.accountId()));
                    }
                    if (!deleted) {
                        mapper.insertAssignment(tenant, UUID.randomUUID(), employeeId, form.organizationId(),
                                start, reason, actor.accountId());
                    }
                    requireChanged(mapper.advanceVersion(tenant, employeeId, employee.version(), actor.accountId()));
                    List<Assignment> updated = mapper.assignments(tenant, employeeId);
                    Assignment updatedPrevious = previous == null ? null : updated.stream()
                            .filter(item -> item.id().equals(previous.id())).findFirst().orElseThrow();
                    return new Change(employeeId, new AssignmentState(employee.version(), previous, current),
                            new AssignmentState(employee.version() + 1, updatedPrevious, deleted ? null : updated.getFirst()));
                });
    }

    private static void requireAssignmentFields(AssignmentForm form) {
        if (form.organizationId() == null || form.validFrom() == null) {
            throw OrgException.invalid("조직과 소속 적용일을 입력해 주세요.");
        }
    }

    private void validateAssignment(UUID tenant, Employee employee, AssignmentForm form) {
        LocalDate start = form.validFrom();
        if (start.isBefore(commands.today()) || start.isBefore(employee.joinedOn())
                || employee.leftOn() != null && start.isAfter(employee.leftOn())) {
            throw OrgException.invalid("소속 적용일은 오늘 이후의 재직 기간 안이어야 합니다.");
        }
        Boolean active = mapper.organizationActive(tenant, form.organizationId());
        if (active == null) throw OrgException.notFound();
        if (!active) throw OrgException.invalid("활성 조직에만 소속을 배정할 수 있습니다.");
    }

    Employee requireEmployee(UUID tenantId, UUID id) {
        Employee employee = mapper.get(tenantId, id);
        if (employee == null) throw OrgException.notFound();
        return employee;
    }

    private EmployeeValues normalize(EmployeeForm form, boolean creating) {
        String number = creating && (form.employeeNo() == null || form.employeeNo().isBlank())
                ? null : requiredText(form.employeeNo(), 40, "사번");
        String name = requiredText(form.displayName(), 120, "이름");
        if (form.joinedOn() == null || form.leftOn() != null && form.leftOn().isBefore(form.joinedOn())) {
            throw OrgException.invalid("입사일을 입력하고 마지막 재직일은 입사일 이후로 지정해 주세요.");
        }
        return new EmployeeValues(number, name, form.joinedOn(), form.leftOn(), form.active());
    }

    private void requireChanged(int rows) {
        if (rows != 1) throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
    }

    private record EmployeeValues(String employeeNo, String displayName, LocalDate joinedOn,
                                  LocalDate leftOn, boolean active) { }
    private record AssignmentState(long employeeVersion, Assignment previous, Assignment current) { }
}
