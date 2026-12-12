package kr.tna.org;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.AppointmentTypes.Policy;
import kr.tna.org.AppointmentTypes.Type;
import kr.tna.org.EmployeeOnboardingData.OrganizationOption;
import kr.tna.org.EmployeePersonnelData.Stored;
import kr.tna.org.OrgData.Assignment;
import kr.tna.org.OrgData.AssignmentForm;
import kr.tna.org.OrgData.Employee;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import static kr.tna.org.OrgCommands.*;

@Service
final class EmployeeAppointmentService {
    record View(String type, String q, List<Policy> appointmentTypes, List<Employee> employees, Employee employee,
                long personnelVersion, List<OrganizationOption> organizations,
                Map<String, List<PersonnelCodeOptions.Option>> personnelCodes, LocalDate today, boolean publicDemo,
                List<Confirmed> confirmed) { }
    record Confirmed(UUID id, String employeeName, String type, LocalDate effectiveOn, String reason,
                     String organizationName, String gradeName, String positionName, String jobName,
                     boolean cancelled, String cancellationReason, boolean cancelAllowed) { }
    record Input(String type, UUID employeeId, Long expectedVersion, Long expectedPersonnelVersion,
                 LocalDate effectiveOn, UUID organizationId, String gradeName, String positionName, String jobName,
                 UUID commandId, String reason) { }
    record Cancel(UUID appointmentId, UUID commandId, String reason) { }
    private record Snapshot(String employeeName, String type, String effectiveOn, String organizationName,
                            String gradeName, String positionName, String jobName, Boolean noteProvided, Rollback rollback) { }
    private record Rollback(long sequence, OrganizationChange organization) { }
    private record OrganizationChange(Period previous, Period closed, Period added) { }
    private record Period(UUID id, UUID organizationId, String start, String end, long version) {
        static Period from(Assignment assignment) {
            return assignment == null ? null : new Period(assignment.id(), assignment.organizationId(),
                    assignment.validFrom().toString(), Objects.toString(assignment.validTo(), null), assignment.version());
        }

        LocalDate endDate() { return end == null ? null : LocalDate.parse(end); }
    }
    private record Cancellation(UUID employeeId, Period organization, Map<String, String> restoredCodes, boolean noteProvided) { }

    private final OrgCommands commands;
    private final AppointmentTypes types;
    private final AppointmentMapper mapper;
    private final EmployeeService employees;
    private final EmployeeAdminMapper assignments;
    private final EmployeeOnboardingMapper directory;
    private final EmployeePersonnelMapper personnel;
    private final PersonnelCategoryMapper codes;
    private final boolean publicDemo;
    private final JsonMapper json = JsonMapper.builder().build();

    EmployeeAppointmentService(OrgCommands commands, AppointmentTypes types, AppointmentMapper mapper,
                               EmployeeService employees, EmployeeAdminMapper assignments, EmployeeOnboardingMapper directory,
                               EmployeePersonnelMapper personnel, PersonnelCategoryMapper codes, Environment environment) {
        this.commands = commands;
        this.types = types;
        this.mapper = mapper;
        this.employees = employees;
        this.assignments = assignments;
        this.directory = directory;
        this.personnel = personnel;
        this.codes = codes;
        this.publicDemo = environment.matchesProfiles("public-demo");
    }

    View view(TnaPrincipal actor, String type, UUID employeeId, String q) {
        String query = q == null || q.isBlank() ? "" : requiredText(q, 120, "검색어");
        return commands.readShared(actor, () -> {
            UUID tenant = actor.tenantId();
            LocalDate today = commands.today();
            var policies = types.list(tenant);
            String code = type == null ? policies.stream().map(Policy::code)
                    .filter(value -> !Type.HIRE.equals(value)).findFirst().orElse(null) : type;
            if (type != null && (Type.HIRE.equals(type) || policies.stream().noneMatch(policy -> policy.code().equals(type)))) {
                throw OrgException.invalid("재직자에게 적용할 발령구분을 선택해 주세요.");
            }
            if (publicDemo) return new View(code, query, policies, List.of(), null, 0,
                    List.of(), Map.of(), today, true, List.of());
            var selected = employeeId == null ? null : employees.requireEmployee(tenant, employeeId);
            var stored = selected == null ? null : personnel.stored(tenant, selected.id());
            return new View(code, query, policies, mapper.employees(tenant, today, query), selected,
                    EmployeePersonnelService.version(stored), directory.organizations(tenant),
                    PersonnelCodeOptions.group(codes.personnelCodes(tenant)), today, false, mapper.confirmed(tenant, today));
        });
    }

    UUID confirm(TnaPrincipal actor, Input input) {
        if (publicDemo) throw OrgException.forbidden();
        requireExistingEmployeeType(input.type());
        if (input.employeeId() == null) throw OrgException.invalid("발령 대상 사원을 선택해 주세요.");
        var note = AppointmentNote.optional(input.reason(), "재직자 발령 확정");
        String reason = note.auditReason();
        var values = new LinkedHashMap<String, String>();
        addCode(values, "gradeName", input.gradeName(), "직급");
        addCode(values, "positionName", input.positionName(), "직책");
        addCode(values, "jobName", input.jobName(), "직무");
        String action = "EMPLOYEE_APPOINTMENT_CONFIRM";
        return commands.execute(actor, input.commandId(), action, "EMPLOYEE",
                fingerprint(action, input.type(), input.employeeId(), input.expectedVersion(), input.expectedPersonnelVersion(),
                        input.effectiveOn(), input.organizationId(), values, note.text()), reason, () -> {
                    UUID tenant = actor.tenantId();
                    Employee employee = employees.requireEmployee(tenant, input.employeeId());
                    LocalDate today = commands.today();
                    LocalDate date = input.effectiveOn();
                    if (!employee.active() || employee.joinedOn().isAfter(today)
                            || date == null || date.getYear() > 9999 || date.isBefore(today)
                            || employee.leftOn() != null && date.isAfter(employee.leftOn())) {
                        throw OrgException.invalid("발령일은 오늘 이후의 재직 기간 안이어야 합니다.");
                    }
                    checkVersion(input.expectedVersion(), employee.version());
                    var submitted = new LinkedHashMap<String, Object>(values);
                    submitted.put("organizationId", input.organizationId());
                    AppointmentTypes.validateFields(types.policy(tenant, input.type()).fields(), submitted);
                    if (!values.isEmpty() && !date.equals(today)) {
                        throw OrgException.invalid("직급·직책·직무의 적용일은 오늘만 선택할 수 있습니다.");
                    }
                    Stored before = personnel.stored(tenant, employee.id());
                    checkVersion(input.expectedPersonnelVersion(), EmployeePersonnelService.version(before));
                    PersonnelCodeOptions.validate(PersonnelCodeOptions.group(codes.personnelCodes(tenant)), values, before);
                    String grade = before == null ? null : before.gradeName();
                    String position = before == null ? null : before.positionName();
                    String job = before == null ? null : before.jobName();
                    String nextGrade = values.getOrDefault("gradeName", grade);
                    String nextPosition = values.getOrDefault("positionName", position);
                    String nextJob = values.getOrDefault("jobName", job);
                    boolean changeCodes = !Objects.equals(grade, nextGrade) || !Objects.equals(position, nextPosition)
                            || !Objects.equals(job, nextJob);
                    if (input.organizationId() == null && !changeCodes) {
                        throw OrgException.invalid("기존 값과 다른 직무·직급·직책을 선택해 주세요.");
                    }
                    EmployeeService.AssignmentChange organization = null;
                    if (input.organizationId() != null) {
                        var assignment = new AssignmentForm(input.organizationId(), date, input.expectedVersion(), reason, input.commandId());
                        organization = employees.applyAssignment(actor, employee, assignment, reason);
                    }
                    if (changeCodes) {
                        long version = EmployeePersonnelService.version(before);
                        var after = new Stored(before == null ? null : before.birthDate(), nextGrade, nextPosition, nextJob,
                                before == null ? null : before.photoContentType(), before == null ? null : before.photoBytes(), version + 1);
                        if (personnel.save(tenant, employee.id(), after, version, actor.accountId()) != 1) {
                            throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 인사정보를 확인해 주세요.");
                        }
                    }
                    String name = employee.displayName();
                    var periodChange = organization == null ? null : new OrganizationChange(Period.from(organization.previous()),
                            Period.from(organization.closed()), Period.from(organization.added()));
                    var rollback = new Rollback(mapper.nextConfirmationSequence(tenant, employee.id()), periodChange);
                    return new Change(employee.id(),
                            new Snapshot(name, input.type(), date.toString(), organization == null || organization.previous() == null
                                    ? null : organization.previous().organizationName(),
                                    values.containsKey("gradeName") ? grade : null, values.containsKey("positionName") ? position : null,
                                    values.containsKey("jobName") ? job : null, null, null),
                            new Snapshot(name, input.type(), date.toString(), organization == null ? null : organization.added().organizationName(),
                                    values.get("gradeName"), values.get("positionName"), values.get("jobName"), note.provided(), rollback));
                });
    }

    UUID cancel(TnaPrincipal actor, Cancel input) {
        if (publicDemo) throw OrgException.forbidden();
        if (input.appointmentId() == null) throw OrgException.invalid("취소할 발령을 선택해 주세요.");
        var note = AppointmentNote.optional(input.reason(), "재직자 발령 확정 취소");
        String action = "EMPLOYEE_APPOINTMENT_CANCEL";
        return commands.execute(actor, input.commandId(), action, "EMPLOYEE_APPOINTMENT",
                fingerprint(action, input.appointmentId(), note.text()), note.auditReason(), () -> {
                    UUID tenant = actor.tenantId();
                    var confirmation = mapper.confirmation(tenant, input.appointmentId());
                    if (confirmation == null) throw OrgException.notFound();
                    UUID employeeId = confirmation.employeeId();
                    if (mapper.lockEmployee(tenant, employeeId) == null) throw OrgException.notFound();
                    if (!input.appointmentId().equals(mapper.latestConfirmation(tenant, employeeId)) ||
                            mapper.cancelled(tenant, input.appointmentId())) {
                        throw OrgException.conflict("아직 취소되지 않은 가장 최근의 발령만 취소할 수 있습니다.");
                    }
                    var before = json.readValue(confirmation.beforeState(), Snapshot.class);
                    var applied = json.readValue(confirmation.afterState(), Snapshot.class);
                    if (applied.rollback() == null || applied.rollback().sequence() <= 0) {
                        throw OrgException.invalid("복원에 필요한 정보가 기록되기 전에 확정한 발령입니다.");
                    }
                    LocalDate date = confirmation.effectiveOn();
                    var employee = employees.requireEmployee(tenant, employeeId);
                    if (!employee.active() || date == null || date.isBefore(commands.today()) ||
                            date.isBefore(employee.joinedOn()) || employee.leftOn() != null && date.isAfter(employee.leftOn())) {
                        throw OrgException.invalid("서울 기준 오늘 이후의 재직 기간에 적용되는 발령만 취소할 수 있습니다.");
                    }
                    var org = applied.rollback().organization();
                    if (mapper.hasDownstreamWork(tenant, employeeId, date, org == null ? null : org.added().id())) {
                        throw OrgException.conflict("발령일 이후의 근태·결재·조직 업무에 사용된 발령은 취소할 수 없습니다.");
                    }
                    var restored = restoreCodes(actor, employeeId, before, applied);
                    if (org == null && restored.isEmpty()) throw OrgException.invalid("복원할 발령 정보가 없습니다.");
                    var restoredOrganization = org == null ? null : restoreOrganization(actor, employee, org, date);
                    return new Change(input.appointmentId(), applied,
                            new Cancellation(employeeId, restoredOrganization, restored, note.provided()));
                });
    }

    private Period restoreOrganization(TnaPrincipal actor, Employee employee, OrganizationChange change, LocalDate date) {
        UUID tenant = actor.tenantId(), employeeId = employee.id();
        var current = assignments.assignments(tenant, employeeId);
        var latest = current.isEmpty() ? null : Period.from(current.getFirst());
        var previous = current.size() < 2 ? null : Period.from(current.get(1));
        if (!Objects.equals(latest, change.added()) || latest == null || latest.end() != null ||
                !latest.start().equals(date.toString()) || !Objects.equals(previous, change.closed())) {
            throw OrgException.conflict("이후 소속 발령이 변경되었습니다. 최신 내역을 확인해 주세요.");
        }
        boolean restoreEnd = !Objects.equals(change.previous(), change.closed());
        if (restoreEnd && !Boolean.TRUE.equals(assignments.organizationActive(tenant, previous.organizationId()))) {
            throw OrgException.conflict("이전 소속이 비활성화되어 복원할 수 없습니다.");
        }
        requireChanged(assignments.closeAssignment(tenant, latest.id(), date, latest.version(), actor.accountId()));
        if (restoreEnd) {
            requireChanged(assignments.reviseAssignmentEnd(tenant, employeeId, previous.id(), previous.endDate(),
                    change.previous().endDate(), previous.version(), actor.accountId()));
            previous = new Period(previous.id(), previous.organizationId(), previous.start(), change.previous().end(), previous.version() + 1);
        }
        requireChanged(assignments.advanceVersion(tenant, employeeId, employee.version(), actor.accountId()));
        return previous;
    }

    private Map<String, String> restoreCodes(TnaPrincipal actor, UUID employeeId, Snapshot before, Snapshot applied) {
        boolean grade = !Objects.equals(before.gradeName(), applied.gradeName());
        boolean position = !Objects.equals(before.positionName(), applied.positionName());
        boolean job = !Objects.equals(before.jobName(), applied.jobName());
        if (!(grade || position || job)) return Map.of();
        UUID tenant = actor.tenantId();
        var current = personnel.stored(tenant, employeeId);
        if (current == null || grade && !Objects.equals(current.gradeName(), applied.gradeName()) ||
                position && !Objects.equals(current.positionName(), applied.positionName()) ||
                job && !Objects.equals(current.jobName(), applied.jobName())) {
            throw OrgException.conflict("직급·직책·직무의 최신값이 발령 당시와 다릅니다.");
        }
        var next = new Stored(current.birthDate(), grade ? before.gradeName() : current.gradeName(),
                position ? before.positionName() : current.positionName(), job ? before.jobName() : current.jobName(),
                current.photoContentType(), current.photoBytes(), current.version() + 1);
        requireChanged(personnel.save(tenant, employeeId, next, current.version(), actor.accountId()));
        var restored = new LinkedHashMap<String, String>();
        if (grade) restored.put("gradeName", before.gradeName());
        if (position) restored.put("positionName", before.positionName());
        if (job) restored.put("jobName", before.jobName());
        return restored;
    }

    private static void requireChanged(int changed) {
        if (changed != 1) throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 인사정보를 확인해 주세요.");
    }

    private static void addCode(Map<String, String> fields, String key, String value, String label) {
        if (value != null && !value.isBlank()) fields.put(key, requiredText(value, 120, label));
    }

    private static void requireExistingEmployeeType(String type) {
        if (type == null || Type.HIRE.equals(type)) {
            throw OrgException.invalid("재직자에게 적용할 발령구분을 선택해 주세요.");
        }
    }
}
