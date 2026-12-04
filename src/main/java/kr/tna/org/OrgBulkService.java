package kr.tna.org;

import static kr.tna.org.OrgCommands.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.BulkData.*;
import kr.tna.org.OrgData.Employee;
import kr.tna.org.OrgData.Organization;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public final class OrgBulkService {
    private final OrgCommands commands;
    private final OrganizationAdminMapper organizations;
    private final EmployeeAdminMapper employees;
    private final PublicDemoIdentityGuard identityGuard;
    private final EmployeeOnboardingMapper onboarding;
    private final AccountProvisioning provisioning;
    private final OrgChartService charts;
    private final JsonMapper json = JsonMapper.builder().build();

    public OrgBulkService(OrgCommands commands, OrganizationAdminMapper organizations, EmployeeAdminMapper employees,
                          PublicDemoIdentityGuard identityGuard, EmployeeOnboardingMapper onboarding,
                          AccountProvisioning provisioning, OrgChartService charts) {
        this.provisioning = provisioning;
        this.charts = charts;
        this.commands = commands; this.organizations = organizations; this.employees = employees;
        this.identityGuard = identityGuard;
        this.onboarding = onboarding;
    }

    public Result organizations(TnaPrincipal actor, Form<OrganizationRow> form) {
        String reason = validateForm(form);
        List<OrganizationRow> rows = form.rows().stream().map(row -> new OrganizationRow(row.clientRowId(), row.id(),
                row.expectedVersion(), row.operation(), text(row, "code", () -> OrganizationCodes.normalize(row.code())),
                text(row, "name", () -> requiredText(row.name(), 120, "조직 이름")), row.parentId(),
                row.operation() != Operation.DEACTIVATE && row.active(), row.approvalUnit(), sortOrder(row),
                row.parentClientRowId())).toList();
        checkParentReferences(rows);
        String action = "ORGANIZATION_BULK";
        return commands.executeBatch(actor, form.commandId(), action, "ORGANIZATION",
                fingerprint(action, reason, json.writeValueAsString(rows)), reason, () -> {
                    Map<UUID, Organization> before = organizations.options(actor.tenantId()).stream()
                            .collect(Collectors.toMap(Organization::id, value -> value));
                    var createdAt = commands.creationTime();
                    var codes = new OrganizationCodes(createdAt, before.values().stream().map(Organization::code).toList());
                    Map<UUID, Organization> after = new HashMap<>(before);
                    Map<UUID, OrganizationRow> changed = new LinkedHashMap<>();
                    Map<String, UUID> createdIds = new HashMap<>();
                    for (var row : rows) if (row.operation() == Operation.CREATE) createdIds.put(row.clientRowId(), UUID.randomUUID());
                    for (var row : rows) {
                        Organization old = row.id() == null ? null : before.get(row.id());
                        if (row.id() != null && old == null) throw OrgException.notFound();
                        if (old != null) {
                            text(row, "expectedVersion", () -> { checkVersion(row.expectedVersion(), old.version()); return old; });
                            if (row.code() != null && !old.code().equals(row.code())) {
                                throw issue(row, "code", 422, "조직 코드는 변경할 수 없습니다.");
                            }
                        }
                        UUID id = old == null ? createdIds.get(row.clientRowId()) : old.id();
                        String code = old == null ? text(row, "code", () -> codes.issue(row.code())) : old.code();
                        UUID parentId = row.parentClientRowId() == null ? row.parentId() : createdIds.get(row.parentClientRowId());
                        int order = row.sortOrder() != null ? row.sortOrder() : old == null ? 0 : old.sortOrder();
                        after.put(id, new Organization(id, code, row.name(), parentId, row.active(),
                                old == null ? 0 : old.version() + 1, text(row, "approvalUnit",
                                        () -> OrgData.approvalUnit(row.approvalUnit(), old == null ? null : old.approvalUnit())), order));
                        changed.put(id, row);
                    }
                    validateOrganizations(actor, before, after, changed);
                    // New parents must exist before their new children; existing rows keep the request order afterwards.
                    var writeOrder = new ArrayList<>(changed.keySet());
                    writeOrder.sort(Comparator.comparingInt(id -> before.containsKey(id) ? Integer.MAX_VALUE : depth(after, id)));
                    var changes = new ArrayList<BulkData.Change>();
                    for (UUID key : writeOrder) {
                        Organization old = before.get(key), current = after.get(key);
                        if (old == null) changed(organizations.insert(actor.tenantId(), current, actor.accountId(), createdAt));
                        else changed(organizations.update(actor.tenantId(), new Organization(current.id(), current.code(), current.name(),
                                current.parentId(), current.active(), old.version(), current.approvalUnit(), current.sortOrder()), actor.accountId()));
                        changes.add(new BulkData.Change(changed.get(key).clientRowId(), current.id(), current.version(), old, current));
                    }
                    charts.reflect(actor.tenantId(), actor.accountId());
                    return changes;
                });
    }

    /** {@code parentClientRowId}는 같은 요청의 다른 CREATE 행만 가리킬 수 있다. */
    static void checkParentReferences(List<OrganizationRow> rows) {
        Set<String> created = rows.stream().filter(row -> row.operation() == Operation.CREATE)
                .map(OrganizationRow::clientRowId).collect(Collectors.toSet());
        for (var row : rows) {
            if (row.parentClientRowId() == null) continue;
            if (row.parentId() != null) throw issue(row, "parentId", 422, "상위 조직은 하나만 지정해 주세요.");
            if (row.parentClientRowId().equals(row.clientRowId()) || !created.contains(row.parentClientRowId())) {
                throw issue(row, "parentId", 422, "같은 저장의 신규 조직만 상위 조직으로 지정할 수 있습니다.");
            }
        }
    }

    public Result employees(TnaPrincipal actor, Form<EmployeeRow> form) {
        String reason = validateForm(form);
        List<EmployeeRow> rows = form.rows().stream().map(row -> {
            identityGuard.requireMutable(actor, row.id());
            String number = row.operation() == Operation.CREATE && (row.employeeNo() == null || row.employeeNo().isBlank())
                    ? null : text(row, "employeeNo", () -> requiredText(row.employeeNo(), 40, "사번"));
            String name = text(row, "displayName", () -> requiredText(row.displayName(), 120, "이름"));
            if (row.joinedOn() == null) throw issue(row, "joinedOn", 422, "입사일을 입력해 주세요.");
            if (row.leftOn() != null && row.leftOn().isBefore(row.joinedOn())) {
                throw issue(row, "leftOn", 422, "마지막 재직일은 입사일 이후로 지정해 주세요.");
            }
            return new EmployeeRow(row.clientRowId(), row.id(), row.expectedVersion(), row.operation(), number, name,
                    row.joinedOn(), row.leftOn(), row.operation() != Operation.DEACTIVATE && row.active());
        }).toList();
        String action = "EMPLOYEE_BULK";
        return commands.executeBatch(actor, form.commandId(), action, "EMPLOYEE",
                fingerprint(action, reason, json.writeValueAsString(rows)), reason, () -> {
                    Map<UUID, Employee> before = employees.options(actor.tenantId()).stream()
                            .collect(Collectors.toMap(Employee::id, value -> value));
                    Map<UUID, Employee> after = new HashMap<>(before);
                    Map<UUID, EmployeeRow> changed = new LinkedHashMap<>();
                    var numbers = new HashSet<>(employees.employeeNumbers(actor.tenantId()));
                    for (var row : rows) {
                        if (row.operation() == Operation.CREATE && row.employeeNo() != null
                                && onboarding.numberReserved(actor.tenantId(), row.employeeNo())) {
                            throw issue(row, "employeeNo", 409, "발령 대기 중인 사번은 사용할 수 없습니다.");
                        }
                    }
                    rows.stream().filter(row -> row.operation() == Operation.CREATE && row.employeeNo() != null)
                            .map(EmployeeRow::employeeNo).forEach(numbers::add);
                    for (var row : rows) {
                        Employee old = row.id() == null ? null : before.get(row.id());
                        if (row.id() != null && old == null) throw OrgException.notFound();
                        if (old != null) {
                            text(row, "expectedVersion", () -> { checkVersion(row.expectedVersion(), old.version()); return old; });
                            if (!old.employeeNo().equals(row.employeeNo())) throw issue(row, "employeeNo", 422, "사번은 등록 후 변경할 수 없습니다.");
                            if (!old.joinedOn().equals(row.joinedOn()) && onboarding.isConfirmedEmployee(actor.tenantId(), old.id())) {
                                throw issue(row, "joinedOn", 422, "최초 발령이 확정된 사원의 입사일은 변경할 수 없습니다.");
                            }
                        }
                        UUID id = old == null ? UUID.randomUUID() : old.id();
                        String number = row.employeeNo() == null
                                ? text(row, "employeeNo", () -> EmployeeNumbers.next(row.joinedOn(), numbers)) : row.employeeNo();
                        numbers.add(number);
                        after.put(id, new Employee(id, number, row.displayName(), row.joinedOn(), row.leftOn(), row.active(),
                                old == null ? 0 : old.version() + 1));
                        changed.put(id, row);
                    }
                    for (var entry : changed.entrySet()) {
                        Employee current = after.get(entry.getKey());
                        if (after.values().stream().anyMatch(value -> !value.id().equals(current.id())
                                && value.employeeNo().equals(current.employeeNo()))) {
                            throw issue(entry.getValue(), "employeeNo", 409, "이미 사용 중인 사번입니다.");
                        }
                    }
                    var administrators = employees.administratorEmployees(actor.tenantId());
                    boolean removal = changed.keySet().stream().anyMatch(id -> {
                        Employee old = before.get(id), current = after.get(id);
                        return old != null && administrators.contains(id) && eligible(old) && employmentChanged(old, current)
                                && (!current.active() || current.leftOn() != null || current.joinedOn().isAfter(commands.today()));
                    });
                    if (removal && administrators.stream().map(after::get).noneMatch(value -> value != null
                            && eligible(value) && value.leftOn() == null)) {
                        throw issue(first(rows), "active", 422, "다른 재직 중인 활성 담당자를 지정한 뒤 재직 상태를 변경해 주세요.");
                    }
                    var changes = new ArrayList<BulkData.Change>();
                    for (var entry : changed.entrySet()) {
                        Employee old = before.get(entry.getKey()), current = after.get(entry.getKey());
                        try {
                            EmployeeService.requireOpenEmployment(employees, actor.tenantId(), old, current.joinedOn(), current.leftOn());
                        } catch (OrgException conflict) {
                            String field = old == null || !old.joinedOn().equals(current.joinedOn()) ? "joinedOn" : "leftOn";
                            throw issue(entry.getValue(), field, conflict.status(), conflict.getMessage());
                        }
                        if (old == null) {
                            changed(employees.insert(actor.tenantId(), current, actor.accountId()));
                            if (!identityGuard.publicDemo()) {
                                provisioning.provision(actor.tenantId(), current.id(), current.joinedOn());
                            }
                        } else {
                            changed(employees.update(actor.tenantId(), current, old.version(), actor.accountId()));
                            if (employmentChanged(old, current)) employees.revokeSessions(actor.tenantId(), current.id());
                        }
                        changes.add(new BulkData.Change(entry.getValue().clientRowId(), current.id(), current.version(), old, current));
                    }
                    return changes;
                });
    }

    public List<Organization> organizationOriginals(TnaPrincipal actor, List<Organization> page, List<OrganizationRow> dirty) {
        return commands.read(actor, () -> {
            var fresh = organizations.options(actor.tenantId()).stream().collect(Collectors.toMap(Organization::id, value -> value));
            var ids = new LinkedHashSet<UUID>();
            page.forEach(row -> ids.add(row.id()));
            addDraftIds(ids, dirty);
            requireDraftIds(fresh.keySet(), dirty);
            return ids.stream().filter(fresh::containsKey).map(fresh::get).toList();
        });
    }

    public List<Employee> employeeOriginals(TnaPrincipal actor, List<Employee> page, List<EmployeeRow> dirty) {
        return commands.read(actor, () -> {
            var ids = new LinkedHashSet<UUID>();
            page.forEach(row -> ids.add(row.id()));
            addDraftIds(ids, dirty);
            var requested = List.copyOf(ids);
            var fresh = new HashMap<UUID, Employee>();
            for (int offset = 0; offset < requested.size(); offset += 50) {
                for (var row : employees.getMany(actor.tenantId(), requested.subList(offset, Math.min(offset + 50, requested.size())))) {
                    fresh.put(row.id(), row);
                }
            }
            requireDraftIds(fresh.keySet(), dirty);
            return requested.stream().filter(fresh::containsKey).map(fresh::get).toList();
        });
    }

    private static void addDraftIds(Set<UUID> ids, List<? extends Row> dirty) {
        if (dirty.size() <= 50) {
            dirty.stream().filter(row -> row.operation() != Operation.CREATE && row.id() != null)
                    .forEach(row -> ids.add(row.id()));
        }
    }

    private static void requireDraftIds(Set<UUID> available, List<? extends Row> dirty) {
        if (dirty.size() <= 50 && dirty.stream().anyMatch(row -> row.operation() != Operation.CREATE
                && row.id() != null && !available.contains(row.id()))) throw OrgException.notFound();
    }

    private void validateOrganizations(TnaPrincipal actor, Map<UUID, Organization> before, Map<UUID, Organization> after,
                                       Map<UUID, OrganizationRow> changed) {
        for (var entry : changed.entrySet()) {
            Organization old = before.get(entry.getKey()), current = after.get(entry.getKey());
            if (current.parentId() != null) {
                Organization parent = after.get(current.parentId());
                if (parent == null) throw OrgException.notFound();
                boolean preserved = old != null && !current.active() && Objects.equals(old.parentId(), current.parentId());
                if (!parent.active() && !preserved) throw issue(entry.getValue(), "parentId", 422, "활성 조직만 상위 조직으로 지정할 수 있습니다.");
            }
            if (old != null && old.active() && !current.active()
                    && organizations.hasCurrentOrFutureAssignments(actor.tenantId(), current.id(), commands.today())) {
                throw issue(entry.getValue(), "active", 422, "오늘 또는 미래 소속 배정이 있어 비활성화할 수 없습니다.");
            }
        }
        for (Organization value : after.values()) {
            if (value.active() && value.parentId() != null && !after.get(value.parentId()).active()) {
                var row = changed.getOrDefault(value.parentId(), changed.get(value.id()));
                throw issue(row, "active", 422, "활성 하위 조직이 있어 비활성화할 수 없습니다.");
            }
            Set<UUID> visited = new HashSet<>();
            UUID cursor = value.id();
            while (cursor != null) {
                if (!visited.add(cursor)) throw issue(changed.values().iterator().next(), "parentId", 422,
                        "조직은 자신이나 하위 조직을 상위 조직으로 지정할 수 없습니다.");
                cursor = after.get(cursor).parentId();
            }
        }
    }

    static Integer sortOrder(OrganizationRow row) {
        if (row.sortOrder() != null && (row.sortOrder() < 0 || row.sortOrder() > 999_999)) {
            throw issue(row, "sortOrder", 422, "순서는 0~999999 사이의 정수로 입력해 주세요.");
        }
        return row.sortOrder();
    }

    private static int depth(Map<UUID, Organization> organizations, UUID id) {
        int depth = 0;
        for (UUID cursor = organizations.get(id).parentId(); cursor != null; cursor = organizations.get(cursor).parentId()) depth++;
        return depth;
    }

    static <R extends Row> String validateForm(Form<R> form) {
        if (form == null || form.commandId() == null) throw new BulkException(422, "명령 식별자가 필요합니다.", "", "commandId");
        String reason;
        try { reason = requiredText(form.reason(), 500, "변경 사유"); }
        catch (OrgException error) { throw new BulkException(error.status(), error.getMessage(), "", "reason"); }
        if (form.rows() == null || form.rows().isEmpty() || form.rows().size() > 50) {
            throw new BulkException(422, "한 번에 변경한 1~50행을 저장해 주세요.", "", "rows");
        }
        Set<String> clientIds = new HashSet<>();
        Set<UUID> ids = new HashSet<>();
        for (R row : form.rows()) {
            if (row == null || row.clientRowId() == null || row.operation() == null) throw new BulkException(422, "행 식별자와 작업이 필요합니다.", "", "rows");
            try {
                if (!UUID.fromString(row.clientRowId()).toString().equals(row.clientRowId())) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) { throw issue(row, "clientRowId", 422, "올바른 행 식별자가 필요합니다."); }
            if (!clientIds.add(row.clientRowId()) || row.id() != null && !ids.add(row.id())) throw issue(row, "id", 422, "같은 행이나 대상을 중복 저장할 수 없습니다.");
            if (row.operation() == Operation.CREATE && (row.id() != null || row.expectedVersion() != null)) throw issue(row, "id", 422, "신규 행에 기존 식별자나 버전을 지정할 수 없습니다.");
            if (row.operation() != Operation.CREATE && (row.id() == null || row.expectedVersion() == null || row.expectedVersion() < 0)) throw issue(row, "expectedVersion", 422, "기존 행의 식별자와 현재 버전이 필요합니다.");
        }
        return reason;
    }

    private boolean eligible(Employee value) {
        return value.active() && !value.joinedOn().isAfter(commands.today())
                && (value.leftOn() == null || !value.leftOn().isBefore(commands.today()));
    }
    private static boolean employmentChanged(Employee before, Employee after) {
        return before.active() != after.active() || !before.joinedOn().equals(after.joinedOn()) || !Objects.equals(before.leftOn(), after.leftOn());
    }
    private static <R extends Row> R first(List<R> rows) { return rows.getFirst(); }
    static <T> T text(Row row, String field, Supplier<T> action) {
        try { return action.get(); }
        catch (OrgException error) { throw issue(row, field, error.status(), error.getMessage()); }
    }
    private static BulkException issue(Row row, String field, int status, String message) {
        return new BulkException(status, message, row == null ? "" : row.clientRowId(), field);
    }
    private static void changed(int count) {
        if (count != 1) throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
    }
}
