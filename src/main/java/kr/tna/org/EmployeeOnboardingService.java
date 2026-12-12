package kr.tna.org;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeOnboardingData.*;
import kr.tna.schedule.ScheduleData.Template;
import kr.tna.schedule.ScheduleData.TemplateVersion;
import kr.tna.schedule.ScheduleMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import static kr.tna.org.OrgCommands.*;

@Service
public class EmployeeOnboardingService {
    private final OrgCommands commands;
    private final EmployeeOnboardingMapper onboarding;
    private final EmployeeAdminMapper employees;
    private final OrganizationAdminMapper organizations;
    private final ScheduleMapper schedules;
    private final EmployeePersonnelMapper personnel;
    private final AccountProvisioning provisioning;
    private final AccountAdminMapper accounts;
    private final AppointmentTypes appointmentTypes;
    private final PersonnelCategoryMapper codeMapper;
    private final EmployeePersonalDetailsMapper details;
    private final Clock clock;
    private final boolean publicDemo;

    public EmployeeOnboardingService(OrgCommands commands, EmployeeOnboardingMapper onboarding,
                                    EmployeeAdminMapper employees, OrganizationAdminMapper organizations,
                                    ScheduleMapper schedules, EmployeePersonnelMapper personnel,
                                    AccountProvisioning provisioning, AccountAdminMapper accounts,
                                    Clock clock, Environment environment, AppointmentTypes appointmentTypes,
                                    PersonnelCategoryMapper codeMapper, EmployeePersonalDetailsMapper details) {
        this.commands = commands;
        this.onboarding = onboarding;
        this.employees = employees;
        this.organizations = organizations;
        this.schedules = schedules;
        this.personnel = personnel;
        this.provisioning = provisioning;
        this.accounts = accounts;
        this.appointmentTypes = appointmentTypes;
        this.codeMapper = codeMapper;
        this.details = details;
        this.clock = clock;
        this.publicDemo = environment.matchesProfiles("public-demo");
    }

    public View view(TnaPrincipal actor, String q, State state, LocalDate from, LocalDate to, int page,
                     UUID id, Form draft, Action action, boolean retrySameCommand, Workspace workspace) {
        int offset = offset(page);
        String query = q == null || q.isBlank() ? "" : requiredText(q, 120, "이름 검색어");
        if (invalidYear(from) || invalidYear(to) || from != null && to != null && from.isAfter(to)) {
            throw OrgException.invalid("조회 시작일과 종료일을 확인해 주세요.");
        }
        return commands.read(actor, () -> {
            UUID tenant = actor.tenantId();
            onboarding.lock(tenant);
            var asOf = clock.instant();
            var today = asOf.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
            var rows = onboarding.list(tenant, query, state, from, to, offset, workspace == Workspace.APPOINTMENTS,
                    workspace == Workspace.HIRING && state == null);
            Row selected = id == null ? null : requireRow(tenant, id);
            Row detail = !publicDemo && workspace == Workspace.APPOINTMENTS && selected != null
                    && selected.state() == State.CONFIRMED && canCancel(tenant, selected, today)
                    ? selected.allowCancellation() : selected;
            boolean editable = !publicDemo && (workspace == Workspace.ONBOARDING && (detail == null
                    || detail.state() == State.PLANNED && detail.reservedEmployeeNo() == null)
                    || workspace == Workspace.APPOINTMENTS && detail != null && detail.appointmentPending());
            var organizationOptions = editable ? onboarding.organizations(tenant) : List.<OrganizationOption>of();
            var scheduleOptions = editable ? onboarding.scheduleVersions(tenant) : List.<ScheduleOption>of();
            UUID originalVersion = detail == null || workspace == Workspace.HIRING ? null : detail.scheduleVersionId();
            var scheduleDays = editable || originalVersion != null
                    ? onboarding.scheduleDays(tenant, editable ? null : originalVersion) : List.<ScheduleDayOption>of();

            boolean duplicate = detail != null && detail.state() == State.PLANNED
                    && onboarding.possibleDuplicate(tenant, id, detail.displayName(), detail.joinedOn());
            var employee = publicDemo || detail == null || detail.employeeId() == null ? null
                    : employees.get(tenant, detail.employeeId());
            var account = employee == null ? null : accounts.account(tenant, employee.id());
            UUID personnelId = employee != null ? employee.id()
                    : !publicDemo && workspace == Workspace.APPOINTMENTS && detail != null && detail.appointmentPending()
                        ? onboarding.reusableEmployeeId(tenant, detail.id()) : null;
            var stored = personnelId == null ? null : personnel.stored(tenant, personnelId);
            Form form = draft != null ? draft : newForm(detail, today, organizationOptions, scheduleOptions, stored);
            String accountStatus = employee == null ? null : AccountStatus.of(account != null,
                    account != null && account.active(), account == null ? null : account.activationExpiresAt(),
                    account == null ? 0 : account.activationFailures(), stored != null && stored.birthDate() != null, asOf).label();
            return new View(asOf, today, query, state, from, to, page, rows.size() > 50,
                    rows.stream().limit(50).toList(), detail, organizationOptions, scheduleOptions, scheduleDays, form, publicDemo, action,
                    duplicate, accountStatus, retrySameCommand, appointmentTypes.list(tenant),
                    workspace == Workspace.APPOINTMENTS && editable ? PersonnelCodeOptions.group(codeMapper.personnelCodes(tenant)) : Map.of());
        });
    }

    public UUID save(TnaPrincipal actor, UUID id, Form form, boolean basicOnly) {
        requireMutable();
        String name = requiredText(form.displayName(), 120, "이름");
        String action = id == null ? "ONBOARDING_CREATE" : "ONBOARDING_EDIT";
        var note = basicOnly ? AppointmentNote.optional(form.reason(), id == null ? "채용자 등록" : "채용정보 수정")
                : AppointmentNote.required(form.reason(), "변경 사유");
        String english = optionalText(form.englishName(), "영문성명");
        String hireType = optionalText(form.hireType(), "입사구분");
        if (hireType != null && !Set.of("NEW", "EXPERIENCED", "TRANSFER").contains(hireType)) {
            throw OrgException.invalid("입사구분을 선택해 주세요.");
        }
        if (form.recognizedCareerMonths() != null
                && (form.recognizedCareerMonths() < 0 || form.recognizedCareerMonths() > 1200)) {
            throw OrgException.invalid("인정경력은 0~1200개월로 입력해 주세요.");
        }
        if (invalidYear(form.groupJoinedOn())) throw OrgException.invalid("그룹입사일을 확인해 주세요.");
        var input = new Form(name, form.joinedOn(), form.leftOn(), form.organizationId(), form.scheduleVersionId(),
                null, form.expectedVersion(), null, null, form.commandId(), note.text(), form.birthDate(),
                english, hireType, form.groupJoinedOn(), form.recognizedCareerMonths(), null, null, null);
        // ADR 0008: 생년월일은 명령 지문과 감사에 넣지 않는다.
        String hash = fingerprint(action, id, name, input.joinedOn(), input.leftOn(), input.organizationId(),
                input.scheduleVersionId(), input.expectedVersion(), note.text());
        return commands.execute(actor, input.commandId(), action, "EMPLOYEE_ONBOARDING",
                basicOnly ? fingerprint(hash, Workspace.HIRING, english, hireType,
                        input.groupJoinedOn(), input.recognizedCareerMonths()) : hash, note.auditReason(), () -> {
                    UUID tenant = actor.tenantId();
                    Row previous = id == null ? null : requirePlanned(tenant, id, input.expectedVersion());
                    if (previous != null && !basicOnly && previous.appointmentPending()) {
                        throw OrgException.conflict("발령 대기 중입니다. 채용으로 되돌린 뒤 수정해 주세요.");
                    }
                    validateDates(input.joinedOn(), input.leftOn());
                    validateBirthDate(input.birthDate(), input.joinedOn());
                    if (input.organizationId() != null) activeOrganization(tenant, input.organizationId());
                    if (input.scheduleVersionId() != null) activeSchedule(tenant, input.scheduleVersionId(), input.joinedOn());
                    UUID target = previous == null ? UUID.randomUUID() : id;
                    if (previous == null) changed(onboarding.insert(tenant, target, input, actor.accountId()));
                    else changed(onboarding.edit(tenant, target, input, basicOnly, actor.accountId()));
                    return new Change(target, audit(previous, null), audit(requireRow(tenant, target), note));
                });
    }

    public void hiringBatch(TnaPrincipal actor, UUID commandId, HiringBatchAction action, List<HiringBatchRow> rows) {
        requireMutable();
        if (action == null || rows == null || rows.isEmpty() || rows.size() > 50) {
            throw OrgException.invalid("한 번에 처리할 채용 건을 1~50건 선택해 주세요.");
        }
        var ids = new HashSet<UUID>();
        for (var row : rows) {
            if (row == null || row.id() == null || row.expectedVersion() == null || row.expectedVersion() < 0 || !ids.add(row.id())) {
                throw OrgException.invalid("중복되거나 올바르지 않은 채용 건이 있습니다. 목록을 다시 조회해 주세요.");
            }
        }
        commands.executeBatch(actor, commandId, "ONBOARDING_" + action.name() + "_BATCH", "EMPLOYEE_ONBOARDING",
                fingerprint(action, rows), action.reason, () -> {
                    UUID tenant = actor.tenantId(), account = actor.accountId();
                    var numbers = action == HiringBatchAction.GENERATE_NUMBER
                            ? new ArrayList<>(employees.employeeNumbers(tenant)) : new ArrayList<String>();
                    var changes = new ArrayList<BulkData.Change>(rows.size());
                    for (var input : rows) {
                        var before = onboarding.find(tenant, input.id());
                        if (before == null) throw OrgException.conflict("선택한 채용 건을 찾을 수 없습니다. 목록을 다시 조회해 주세요.");
                        try {
                            applyHiringBatch(tenant, account, action, input, before, numbers);
                        } catch (OrgException rejected) {
                            throw new OrgException(rejected.status(), before.displayName() + " 님 · " + rejected.getMessage());
                        }
                        var after = requireRow(tenant, input.id());
                        changes.add(new BulkData.Change(input.id().toString(), input.id(), after.version(),
                                audit(before, null), audit(after, null)));
                    }
                    return changes;
                });
    }

    private void applyHiringBatch(UUID tenant, UUID actor, HiringBatchAction action, HiringBatchRow input,
                                  Row before, List<String> numbers) {
        checkVersion(input.expectedVersion(), before.version());
        if (before.state() != State.PLANNED) throw OrgException.conflict("입사 예정 상태의 채용 건만 처리할 수 있습니다.");
        if (action != HiringBatchAction.DELETE && before.appointmentPending()) {
            throw OrgException.conflict("이미 발령처리로 전달한 채용 건입니다.");
        }
        switch (action) {
            case GENERATE_NUMBER -> {
                if (before.reservedEmployeeNo() != null) throw OrgException.conflict("이미 사번이 있습니다.");
                validateDates(before.joinedOn(), before.leftOn());
                String number = EmployeeNumbers.next(before.joinedOn(), numbers);
                changed(onboarding.updateQueue(tenant, before.id(), before.version(), number, false, actor));
                numbers.add(number);
            }
            case SEND_TO_APPOINTMENTS -> {
                if (before.reservedEmployeeNo() == null) throw OrgException.invalid("사번을 먼저 생성해 주세요.");
                validateHandoff(before);
                changed(onboarding.updateQueue(tenant, before.id(), before.version(), null, true, actor));
            }
            case DELETE -> changed(onboarding.withdraw(tenant, before.id(), before.version(), actor));
        }
    }

    private void validateHandoff(Row planned) {
        requiredText(planned.displayName(), 120, "이름");
        validateDates(planned.joinedOn(), planned.leftOn());
        validateBirthDate(planned.birthDate(), planned.joinedOn());
    }

    public UUID setAppointmentPending(TnaPrincipal actor, UUID id, Form form, boolean pending) {
        requireMutable();
        String action = pending ? "ONBOARDING_HANDOFF" : "ONBOARDING_RETURN";
        var note = AppointmentNote.optional(form.reason(), pending ? "최초 발령 요청" : "채용으로 반환");
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE_ONBOARDING",
                fingerprint(action, id, form.expectedVersion(), note.text()), note.auditReason(), () -> {
                    UUID tenant = actor.tenantId();
                    Row planned = requirePlanned(tenant, id, form.expectedVersion());
                    if (pending == planned.appointmentPending()) {
                        throw OrgException.conflict("발령 대기 상태가 변경되었습니다. 최신 내용을 확인해 주세요.");
                    }
                    String number = null;
                    if (pending) {
                        validateHandoff(planned);
                        if (planned.reservedEmployeeNo() == null) {
                            number = EmployeeNumbers.next(planned.joinedOn(), employees.employeeNumbers(tenant));
                        }
                    }
                    changed(onboarding.updateQueue(tenant, id, planned.version(), number, pending, actor.accountId()));
                    return new Change(id, audit(planned, null), audit(requireRow(tenant, id), note));
                });
    }

    public UUID confirm(TnaPrincipal actor, UUID id, Form form, boolean appointment) {
        requireMutable();
        String number = form.employeeNo() == null || form.employeeNo().isBlank() ? null
                : requiredText(form.employeeNo(), 40, "사번");
        var note = appointment ? AppointmentNote.optional(form.reason(), "최초 발령 확정")
                : AppointmentNote.required(form.reason(), "확정 사유");
        String reason = note.auditReason();
        String action = "ONBOARDING_CONFIRM";
        var info = new LinkedHashMap<String, String>();
        info.put("gradeName", optionalText(form.gradeName(), "직급"));
        info.put("positionName", optionalText(form.positionName(), "직책"));
        info.put("jobName", optionalText(form.jobName(), "직무"));
        String hash = fingerprint(action, id, form.expectedVersion(), form.organizationId(),
                form.expectedOrganizationVersion(), form.scheduleVersionId(), form.expectedTemplateVersion(), number, note.text());
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE_ONBOARDING",
                appointment ? fingerprint(hash, Workspace.APPOINTMENTS, info) : hash, reason, () -> {
                    UUID tenant = actor.tenantId(), account = actor.accountId();
                    Row planned = requirePlanned(tenant, id, form.expectedVersion());
                    String reserved = planned.reservedEmployeeNo();
                    if (appointment && (!planned.appointmentPending() || reserved == null)) {
                        throw OrgException.conflict("채용 화면에서 먼저 발령처리로 보내 주세요.");
                    }
                    if (!appointment && reserved != null) {
                        throw OrgException.conflict("예약 사번은 발령처리 화면에서 확정해 주세요.");
                    }
                    requiredText(planned.displayName(), 120, "이름");
                    validateDates(planned.joinedOn(), planned.leftOn());
                    if (planned.birthDate() == null) throw OrgException.invalid("생년월일을 입력한 뒤 확정해 주세요.");
                    var reusable = appointment ? reusableEmployee(tenant, id) : null;
                    if (reusable != null) employees.requireOpen(tenant, planned.joinedOn(), planned.leftOn());
                    var previous = reusable == null ? null : personnel.stored(tenant, reusable.id());
                    var fields = new LinkedHashMap<String, Object>(info);
                    fields.put("organizationId", form.organizationId());
                    fields.put("scheduleVersionId", form.scheduleVersionId());
                    var policy = appointmentTypes.policy(tenant, AppointmentTypes.Type.HIRE).fields();
                    AppointmentTypes.validateFields(policy, fields);
                    if (info.values().stream().anyMatch(java.util.Objects::nonNull)) {
                        PersonnelCodeOptions.validate(PersonnelCodeOptions.group(codeMapper.personnelCodes(tenant)), info, previous);
                    }
                    var organization = activeOrganization(tenant, form.organizationId());
                    checkVersion(form.expectedOrganizationVersion(), organization.version());
                    var selected = activeSchedule(tenant, form.scheduleVersionId(), planned.joinedOn());
                    checkVersion(form.expectedTemplateVersion(), selected.template().version());
                    if ("99999".equals(number)) throw OrgException.invalid("예약 사번 99999는 사용할 수 없습니다.");
                    if (number != null && onboarding.numberReserved(tenant, number)) {
                        throw OrgException.conflict("다른 발령 대기 건의 예약 사번은 사용할 수 없습니다.");
                    }
                    String assignedNumber = appointment ? reserved : number == null
                            ? EmployeeNumbers.next(planned.joinedOn(), employees.employeeNumbers(tenant)) : number;
                    UUID employeeId = reusable == null ? UUID.randomUUID() : reusable.id();
                    UUID organizationAssignment = UUID.randomUUID(), scheduleAssignment = UUID.randomUUID();
                    long employeeVersion = reusable == null ? 0 : reusable.employeeVersion() + 1;
                    long personnelVersion = reusable == null ? 0 : reusable.personnelVersion();
                    if (reusable == null) {
                        changed(employees.insert(tenant, new OrgData.Employee(employeeId, assignedNumber, planned.displayName(),
                                planned.joinedOn(), planned.leftOn(), true, 0), account));
                    } else {
                        changed(onboarding.restoreEmployee(tenant, employeeId, reusable.employeeVersion(), planned, account));
                    }
                    changed(employees.insertAssignment(tenant, organizationAssignment, employeeId, organization.id(),
                            planned.joinedOn(), reason, account));
                    if (selected.group()) {
                        changed(onboarding.joinGroup(tenant, scheduleAssignment, employeeId, selected.version().id(),
                                selected.template().id(), planned.joinedOn(), planned.leftOn(), reason, account));
                    } else {
                        changed(schedules.insertAssignment(tenant, scheduleAssignment, employeeId, selected.version().id(),
                                planned.joinedOn(), reason, account));
                    }
                    changed(personnel.save(tenant, employeeId, new EmployeePersonnelData.Stored(planned.birthDate(),
                            policy.containsKey("gradeName") || previous == null ? info.get("gradeName") : previous.gradeName(),
                            policy.containsKey("positionName") || previous == null ? info.get("positionName") : previous.positionName(),
                            policy.containsKey("jobName") || previous == null ? info.get("jobName") : previous.jobName(),
                            null, null, personnelVersion + 1),
                            personnelVersion, account));
                    if (reusable != null || planned.englishName() != null || planned.hireType() != null || planned.groupJoinedOn() != null
                            || planned.recognizedCareerMonths() != null) {
                        var personal = new EmployeePersonalDetailsData.Form(
                                planned.hireType() == null ? "UNKNOWN" : planned.hireType(),
                                planned.recognizedCareerMonths(), planned.groupJoinedOn(), planned.englishName(),
                                "UNKNOWN", null, "UNKNOWN", "UNKNOWN", "UNKNOWN", null,
                                null, null, null, null, null, 0L, reason, form.commandId());
                        changed(details.save(tenant, employeeId, personal, personnelVersion + 1,
                                reusable == null ? 0 : reusable.detailsVersion(), account));
                    }
                    if (reusable == null) {
                        provisioning.provision(tenant, employeeId, planned.joinedOn());
                    } else {
                        changed(onboarding.restorePendingAccount(tenant, reusable.accountId(), reusable.authVersion(),
                                AccountProvisioning.expiresAt(planned.joinedOn(), clock)));
                    }
                    changed(onboarding.confirm(tenant, id, planned.version(), organization, selected.version(), selected.template(),
                            employeeId, employeeVersion, organizationAssignment, scheduleAssignment, account));
                    return new Change(id, audit(planned, null), audit(requireRow(tenant, id), note));
                });
    }

    private EmployeeOnboardingMapper.ReusableEmployee reusableEmployee(UUID tenant, UUID id) {
        if (onboarding.reusableEmployeeId(tenant, id) == null) return null;
        var reusable = onboarding.reusableEmployee(tenant, id);
        if (reusable == null) throw OrgException.conflict("취소 당시의 사원 또는 계정 상태가 변경되어 다시 확정할 수 없습니다.");
        return reusable;
    }

    public UUID withdraw(TnaPrincipal actor, UUID id, Form form, boolean hiring) {
        requireMutable();
        var note = hiring ? AppointmentNote.optional(form.reason(), "채용 철회")
                : AppointmentNote.required(form.reason(), "철회 사유");
        String action = "ONBOARDING_WITHDRAW";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE_ONBOARDING",
                fingerprint(action, id, form.expectedVersion(), note.text()), note.auditReason(), () -> {
                    UUID tenant = actor.tenantId();
                    Row planned = requirePlanned(tenant, id, form.expectedVersion());
                    changed(onboarding.withdraw(tenant, id, planned.version(), actor.accountId()));
                    return new Change(id, audit(planned, null), audit(requireRow(tenant, id), note));
                });
    }

    public UUID cancel(TnaPrincipal actor, UUID id, Form form) {
        requireMutable();
        var note = AppointmentNote.optional(form.reason(), "최초 발령 확정취소");
        String action = "ONBOARDING_CANCEL";
        return commands.execute(actor, form.commandId(), action, "EMPLOYEE_ONBOARDING",
                fingerprint(action, id, form.expectedVersion(), note.text()), note.auditReason(), () -> {
                    UUID tenant = actor.tenantId(), account = actor.accountId();
                    Row before = requireRow(tenant, id);
                    checkVersion(form.expectedVersion(), before.version());
                    if (before.state() != State.CONFIRMED || !canCancel(tenant, before, commands.today())) {
                        throw OrgException.conflict("입사일이 지났거나 계정·근태·인사 처리가 시작된 발령은 확정취소할 수 없습니다.");
                    }
                    var employee = employees.get(tenant, before.employeeId());
                    var stored = personnel.stored(tenant, before.employeeId());
                    var personal = details.stored(tenant, before.employeeId());
                    changed(onboarding.disablePendingAccount(tenant, before.employeeId(), employee.version() + 1));
                    changed(employees.closeAssignment(tenant, before.organizationAssignmentId(), before.joinedOn(), 0, account));
                    changed(onboarding.closeInitialSchedule(tenant, before.scheduleAssignmentId(), account));
                    changed(onboarding.disableCancelledEmployee(tenant, before.employeeId(), employee.version(), account));
                    changed(onboarding.recordCancellation(tenant, id, before.version(), stored.birthDate(),
                            personal == null ? 0 : personal.expectedVersion(), account));
                    return new Change(id, audit(before, null), audit(requireRow(tenant, id), note));
                });
    }

    private boolean canCancel(UUID tenant, Row row, LocalDate today) {
        return !row.joinedOn().isBefore(today) && onboarding.cancelEligible(tenant, row.id())
                && employees.closedMonths(tenant, row.joinedOn(), row.leftOn()).isEmpty();
    }

    private Form newForm(Row detail, LocalDate today, List<OrganizationOption> orgOptions, List<ScheduleOption> choices,
                         EmployeePersonnelData.Stored stored) {
        if (detail == null) {
            return new Form("", today, null, null, null, null, null, null, null, UUID.randomUUID(), "", null,
                    null, null, null, null, null, null, null);
        }
        Long organizationVersion = orgOptions.stream().filter(option -> option.id().equals(detail.organizationId()))
                .findFirst().map(OrganizationOption::version).orElse(null);
        Long templateVersion = choices.stream().filter(option -> option.id().equals(detail.scheduleVersionId()))
                .findFirst().map(ScheduleOption::templateVersion).orElse(null);
        return new Form(detail.displayName(), detail.joinedOn(), detail.leftOn(), detail.organizationId(),
                detail.scheduleVersionId(), null, detail.version(), organizationVersion, templateVersion, UUID.randomUUID(), "", detail.birthDate(),
                detail.englishName(), detail.hireType(), detail.groupJoinedOn(), detail.recognizedCareerMonths(),
                stored == null ? null : stored.gradeName(), stored == null ? null : stored.positionName(),
                stored == null ? null : stored.jobName());
    }

    private static String optionalText(String text, String label) {
        return text == null || text.isBlank() ? null : requiredText(text, 120, label);
    }

    private Row requireRow(UUID tenant, UUID id) {
        Row row = onboarding.find(tenant, id);
        if (row == null) throw OrgException.notFound();
        return row;
    }

    private Row requirePlanned(UUID tenant, UUID id, Long expectedVersion) {
        Row row = requireRow(tenant, id);
        if (row.state() != State.PLANNED) throw OrgException.conflict("이미 확정하거나 철회한 예정입니다.");
        checkVersion(expectedVersion, row.version());
        return row;
    }

    private OrgData.Organization activeOrganization(UUID tenant, UUID id) {
        if (id == null) throw OrgException.invalid("최초 소속을 지정해 주세요.");
        var organization = organizations.find(tenant, id);
        if (organization == null) throw OrgException.notFound();
        if (!organization.active()) throw OrgException.invalid("활성 조직을 선택해 주세요.");
        return organization;
    }

    private SelectedSchedule activeSchedule(UUID tenant, UUID id, LocalDate joinedOn) {
        if (id == null) throw OrgException.invalid("최초 근무 버전을 지정해 주세요.");
        var version = schedules.version(tenant, id);
        if (version == null) throw OrgException.notFound();
        var template = schedules.template(tenant, version.templateId());
        if (template == null) throw OrgException.notFound();
        if (!template.active() || joinedOn.isBefore(version.validFrom())) {
            throw OrgException.invalid("입사일에 사용할 수 있는 활성 고정 근무 버전을 선택해 주세요.");
        }
        boolean group = schedules.isWorkGroup(tenant, template.id());
        if (group && !version.id().equals(onboarding.effectiveVersion(tenant, template.id(), joinedOn))) {
            throw OrgException.conflict("입사일의 근무조 개정이 바뀌었습니다. 유효한 개정을 다시 선택해 주세요.");
        }
        return new SelectedSchedule(version, template, group);
    }

    private void validateDates(LocalDate joined, LocalDate last) {
        if (joined == null || invalidYear(joined) || joined.isBefore(commands.today())) {
            throw OrgException.invalid("회사 입사일을 서울 기준 오늘 이후로 지정해 주세요.");
        }
        if (last != null && (invalidYear(last) || last.isBefore(joined))) {
            throw OrgException.invalid("마지막 재직일을 입사일 이후로 지정해 주세요.");
        }
    }

    private void validateBirthDate(LocalDate birthDate, LocalDate joinedOn) {
        if (birthDate == null) throw OrgException.invalid("생년월일을 입력해 주세요.");
        if (birthDate.isBefore(LocalDate.of(1900, 1, 1)) || !birthDate.isBefore(joinedOn) || birthDate.isAfter(commands.today())) {
            throw OrgException.invalid("생년월일은 1900-01-01 이후, 입사일 이전, 오늘 이전으로 입력해 주세요.");
        }
    }

    private void requireMutable() {
        if (publicDemo) throw OrgException.forbidden();
    }

    private static boolean invalidYear(LocalDate date) {
        return date != null && (date.getYear() < 1 || date.getYear() > 9999);
    }

    private static void changed(int rows) {
        if (rows != 1) throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 다시 확인해 주세요.");
    }

    private static AuditState audit(Row row, AppointmentNote note) {
        return row == null ? null : new AuditState(row.state(), row.version(), row.reservedEmployeeNo(), row.organizationId(),
                row.scheduleVersionId(), row.employeeId(), row.organizationAssignmentId(), row.scheduleAssignmentId(),
                note == null ? null : note.provided(), row.appointmentPending());
    }

    private record SelectedSchedule(TemplateVersion version, Template template, boolean group) { }
    private record AuditState(State state, long version, String reservedEmployeeNo, UUID organizationId, UUID scheduleVersionId, UUID employeeId,
                              UUID organizationAssignmentId, UUID scheduleAssignmentId, Boolean noteProvided,
                              boolean appointmentPending) { }
}
