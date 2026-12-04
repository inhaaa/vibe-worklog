package kr.tna.org;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.AdminPersonnelTabCommand.Operation;
import kr.tna.org.EmployeePersonalDetailsData.Entry;
import kr.tna.org.EmployeePersonalDetailsData.EntryFields;
import kr.tna.org.EmployeePersonalDetailsData.EntryForm;
import org.springframework.stereotype.Service;

import static kr.tna.org.OrgCommands.checkVersion;
import static kr.tna.org.OrgCommands.requiredText;

@Service
final class AdminPersonnelTabService {
    static final String ENTRY_PREFIX = "[worklog:personnel-v1] ";
    private static final Set<String> EDUCATION_LEVELS = Set.of("HIGH_SCHOOL", "ASSOCIATE", "BACHELOR",
            "MASTER", "DOCTORATE", "OTHER");
    private static final Set<String> EDUCATION_STATUSES = Set.of("ENROLLED", "GRADUATED", "EXPECTED",
            "ON_LEAVE", "WITHDRAWN", "COMPLETED");

    private final EmployeeService employees;
    private final EmployeePersonnelService personnel;
    private final EmployeePersonalDetailsService details;
    private final OrgCommands commands;
    private final PublicDemoIdentityGuard identityGuard;
    private final PersonnelCategoryMapper categories;

    AdminPersonnelTabService(EmployeeService employees, EmployeePersonnelService personnel,
            EmployeePersonalDetailsService details, OrgCommands commands, PublicDemoIdentityGuard identityGuard,
            PersonnelCategoryMapper categories) {
        this.employees = employees;
        this.personnel = personnel;
        this.details = details;
        this.commands = commands;
        this.identityGuard = identityGuard;
        this.categories = categories;
    }

    void save(TnaPrincipal actor, UUID id, AdminPersonnelTabCommand input) {
        identityGuard.requireMutable(actor, id);
        String reason = input.reason();
        UUID commandId = input.uuid("commandId");
        switch (input.tab()) {
            case BASIC -> saveBasic(actor, id, input, reason, commandId, false);
            case CONTACT -> saveContact(actor, id, input, reason, commandId);
            case FAMILY, EDUCATION, QUALIFICATION, LANGUAGE -> saveEntry(actor, id, input, reason, commandId);
            default -> throw OrgException.forbidden();
        }
    }

    void saveBatch(TnaPrincipal actor, UUID id, AdminPersonnelBatch batch) {
        identityGuard.requireMutable(actor, id);
        var edits = batch.edits();
        String reason = batch.reason();
        commands.execute(actor, batch.commandId(), "EMPLOYEE_PERSONNEL_BATCH_UPDATE", "EMPLOYEE",
                batch.fingerprint(id, reason, edits), reason, () -> {
                    var employee = employees.requireEmployee(actor.tenantId(), id);
                    checkVersion(batch.detailsVersion(), details.current(actor, id).expectedVersion());
                    if (edits.stream().anyMatch(edit -> edit.tab() == PersonnelTab.BASIC)) {
                        checkVersion(batch.employeeVersion(), employee.version());
                        checkVersion(batch.personnelVersion(), EmployeePersonnelService.version(personnel.current(actor, id)));
                    }
                    // 사원 본인의 재직 기간 변경은 세션을 갱신하므로 마지막에 처리한다.
                    edits.stream().sorted(Comparator.comparing(edit -> edit.tab() == PersonnelTab.BASIC))
                            .forEachOrdered(edit -> applyEdit(actor, id, edit, reason));
                    return new OrgCommands.Change(id, null, Map.of("changeCount", edits.size()));
                });
    }

    void saveCategoryBatch(TnaPrincipal actor, PersonnelCategoryBatch batch) {
        if (identityGuard.publicDemo()) throw OrgException.forbidden();
        var edits = batch.edits();
        String reason = AdminPersonnelBatch.reason(batch.changeReason());
        commands.execute(actor, batch.commandId(), "EMPLOYEE_PERSONNEL_CATEGORY_BATCH_UPDATE", "PERSONNEL",
                batch.fingerprint(reason, edits), reason, () -> {
                    var checkedEmployees = new HashSet<UUID>();
                    boolean basic = edits.getFirst().edit().tab() == PersonnelTab.BASIC;
                    Map<String, List<PersonnelCodeOptions.Option>> codeOptions = basic
                            ? PersonnelCodeOptions.group(categories.personnelCodes(actor.tenantId())) : Map.of();
                    // 기본사항에서 본인의 재직 기간을 바꾸면 현재 세션이 갱신될 수 있다.
                    var writeOrder = basic
                            ? edits.stream().sorted(Comparator.comparing(row -> row.employeeId().equals(actor.employeeId()))).toList()
                            : edits;
                    for (var row : writeOrder) {
                        UUID employeeId = row.employeeId();
                        try {
                            if (checkedEmployees.add(employeeId)) {
                                identityGuard.requireMutable(actor, employeeId);
                                var employee = employees.requireEmployee(actor.tenantId(), employeeId);
                                checkVersion(row.detailsVersion(), details.current(actor, employeeId).expectedVersion());
                                if (basic) {
                                    checkVersion(row.employeeVersion(), employee.version());
                                    var current = personnel.current(actor, employeeId);
                                    checkVersion(row.personnelVersion(), EmployeePersonnelService.version(current));
                                    PersonnelCodeOptions.validate(codeOptions, row.edit().fields(), current);
                                }
                            }
                            applyEdit(actor, employeeId, row.edit(), reason);
                        } catch (OrgException failure) {
                            if (failure.status() != 409 && failure.status() != 422) throw failure;
                            throw new PersonnelCategoryBatch.RowFailure(row.clientRowId(), failure);
                        }
                    }
                    return new OrgCommands.Change(actor.tenantId(), null, Map.of(
                            "category", batch.category(), "changeCount", edits.size()));
                });
    }

    private void applyEdit(TnaPrincipal actor, UUID id, AdminPersonnelBatch.Edit edit, String reason) {
        UUID commandId = UUID.randomUUID();
        long version = details.current(actor, id).expectedVersion();
        boolean delete = edit.operation() == AdminPersonnelBatch.Operation.DELETE;
        switch (edit.tab()) {
            case BASIC -> saveBasic(actor, id, batchBasicDraft(actor, id, edit, version), reason, commandId, true);
            case CONTACT -> {
                var values = new TreeMap<>(edit.fields());
                values.put("detailsVersion", Long.toString(version));
                saveContact(actor, id, new AdminPersonnelTabCommand(edit.tab(), values), reason, commandId);
            }
            case FAMILY, EDUCATION, QUALIFICATION, LANGUAGE -> saveBatchEntry(actor, id, edit, reason, commandId, version, delete);
            default -> throw OrgException.forbidden();
        }
    }

    private AdminPersonnelTabCommand batchBasicDraft(TnaPrincipal actor, UUID id, AdminPersonnelBatch.Edit edit, long version) {
        var employee = employees.requireEmployee(actor.tenantId(), id);
        var storedPersonnel = personnel.current(actor, id);
        var storedDetails = details.current(actor, id);
        var values = new TreeMap<String, String>();
        values.put("displayName", employee.displayName());
        values.put("joinedOn", employee.joinedOn().toString());
        values.put("leftOn", Objects.toString(employee.leftOn(), ""));
        if (storedPersonnel != null) {
            values.put("birthDate", Objects.toString(storedPersonnel.birthDate(), ""));
            values.put("gradeName", Objects.toString(storedPersonnel.gradeName(), ""));
            values.put("positionName", Objects.toString(storedPersonnel.positionName(), ""));
            values.put("jobName", Objects.toString(storedPersonnel.jobName(), ""));
        }
        values.put("admissionType", storedDetails.admissionType());
        values.put("recognizedMonths", Objects.toString(storedDetails.recognizedMonths(), ""));
        values.put("groupJoinedOn", Objects.toString(storedDetails.groupJoinedOn(), ""));
        values.put("englishName", Objects.toString(storedDetails.englishName(), ""));
        values.put("maritalStatus", storedDetails.maritalStatus());
        values.put("marriedOn", Objects.toString(storedDetails.marriedOn(), ""));
        values.put("veteranStatus", storedDetails.veteranStatus());
        values.put("disabilityStatus", storedDetails.disabilityStatus());
        values.put("militaryStatus", storedDetails.militaryStatus());
        values.put("militaryBranch", Objects.toString(storedDetails.militaryBranch(), ""));
        values.putAll(edit.fields());
        if (edit.fields().containsKey("maritalStatus") && !"YES".equals(values.get("maritalStatus"))
                && !edit.fields().containsKey("marriedOn")) values.remove("marriedOn");
        if (values.containsKey("employmentStatus")) {
            if (values.get("employmentStatus").isBlank()) values.put("employmentStatus", "UNKNOWN");
            if (values.getOrDefault("effectiveFrom", "").isBlank()) values.put("effectiveFrom", commands.today().toString());
        }
        values.put("employeeVersion", Long.toString(employee.version()));
        values.put("personnelVersion", Long.toString(EmployeePersonnelService.version(storedPersonnel)));
        values.put("detailsVersion", Long.toString(version));
        return new AdminPersonnelTabCommand(edit.tab(), values);
    }

    private void saveBasic(TnaPrincipal actor, UUID id, AdminPersonnelTabCommand input, String reason, UUID commandId,
            boolean batch) {
        String action = "EMPLOYEE_PERSONNEL_BASIC_UPDATE";
        String hash = batch ? OrgCommands.fingerprint(id, action, commandId) : input.fingerprint(id, action, reason);
        commands.execute(actor, commandId, action, "EMPLOYEE", hash, reason, () -> {
            var employeeBefore = employees.requireEmployee(actor.tenantId(), id);
            var personnelBefore = personnel.current(actor, id);
            var detailsBefore = details.current(actor, id);
            long personnelVersion = EmployeePersonnelService.version(personnelBefore);
            checkVersion(input.version("employeeVersion"), employeeBefore.version());
            checkVersion(input.version("personnelVersion"), personnelVersion);
            checkVersion(input.version("detailsVersion"), detailsBefore.expectedVersion());

            String status = input.text("employmentStatus");
            var personnelForm = new EmployeePersonnelData.Form(input.date("birthDate"), input.text("gradeName"),
                    input.text("positionName"), input.text("jobName"), status,
                    status == null || status.isBlank() ? null : input.date("effectiveFrom"),
                    personnelVersion, reason, commandId, Objects.requireNonNullElse(input.text("photoAction"), "KEEP"),
                    input.text("photoData"));
            var detailForm = new EmployeePersonalDetailsData.Form(input.text("admissionType"),
                    input.number("recognizedMonths", "인정경력"), input.date("groupJoinedOn"), input.text("englishName"),
                    input.text("maritalStatus"), input.date("marriedOn"), input.text("veteranStatus"),
                    input.text("disabilityStatus"), input.text("militaryStatus"), input.text("militaryBranch"),
                    null, null, null, null, null, detailsBefore.expectedVersion(), reason, commandId);

            var before = new BasicAudit(employeeBefore.version(), personnelVersion, detailsBefore.expectedVersion());
            var changes = new PersonnelFieldChanges();
            var employeeAfter = employees.saveBasic(actor, employeeBefore, input.text("displayName"),
                    input.date("joinedOn"), input.date("leftOn"));
            changes.employee(employeeBefore, employeeAfter);
            long personnelAfter = personnel.saveBasic(actor, id, personnelBefore, personnelForm, changes);
            long detailsAfter = details.saveBasic(actor, id, detailsBefore, detailForm, changes);
            return new OrgCommands.Change(id, before, changes.state(Map.of("employeeVersion", employeeAfter.version(),
                    "personnelVersion", personnelAfter, "detailsVersion", detailsAfter)));
        });
    }

    private void saveBatchEntry(TnaPrincipal actor, UUID id, AdminPersonnelBatch.Edit edit, String reason,
            UUID commandId, long version, boolean delete) {
        String kind = edit.tab().name();
        if (delete) {
            details.saveBatchEntry(actor, id, edit.recordId(),
                    new EntryForm(kind, null, null, null, null, version, reason, commandId), null, true);
            return;
        }
        Entry before = edit.recordId() == null ? null : details.currentEntry(actor, id, edit.recordId(), kind);
        Map<String, String> values = edit.fields();
        var input = new AdminPersonnelTabCommand(edit.tab(), values);
        boolean family = edit.tab() == PersonnelTab.FAMILY;
        String title = before == null ? null : before.title();
        String detail = before == null ? null : before.detail();
        EntryFields fields = before == null ? EntryFields.EMPTY : before.fields();
        if (family) {
            if (values.containsKey("relationship")) title = familyTitle(input.text("relationship"));
            if (values.containsKey("count")) {
                Integer count = input.number("count", "인원");
                if (count != null && count < 1) throw OrgException.invalid("인원은 1명 이상으로 입력해 주세요.");
                detail = count == null ? null : count + "명";
            }
            String name = values.containsKey("familyName") ? optionalText(input.text("familyName"), 120, "가족 이름") : fields.familyName();
            var birth = values.containsKey("familyBirthDate") ? input.date("familyBirthDate") : fields.familyBirthDate();
            if (name == null && !values.containsKey("familyBirthDate")) birth = null;
            if (birth != null && (name == null || birth.isAfter(commands.today()))) {
                throw OrgException.invalid("가족 이름을 입력하고 생년월일은 오늘 날짜까지 선택해 주세요.");
            }
            fields = new EntryFields(name, birth, null, null, null);
        } else {
            if (values.containsKey("title")) title = input.text("title");
            if (values.containsKey("detail")) {
                String text = optionalText(input.text("detail"), 200 - ENTRY_PREFIX.length(), "상세");
                detail = text == null ? null : ENTRY_PREFIX + text;
            }
            if (edit.tab() == PersonnelTab.EDUCATION) {
                fields = new EntryFields(null, null,
                        values.containsKey("educationLevel") ? optionalChoice(input.text("educationLevel"), EDUCATION_LEVELS, "학력구분") : fields.educationLevel(),
                        values.containsKey("major") ? optionalText(input.text("major"), 120, "전공") : fields.major(),
                        values.containsKey("educationStatus") ? optionalChoice(input.text("educationStatus"), EDUCATION_STATUSES, "학적상태") : fields.educationStatus());
            }
        }
        var from = values.containsKey("effectiveFrom") ? input.date("effectiveFrom") : before == null ? null : before.effectiveFrom();
        var to = values.containsKey("effectiveTo") ? input.date("effectiveTo") : before == null ? null : before.effectiveTo();
        details.saveBatchEntry(actor, id, edit.recordId(), new EntryForm(kind, title, detail, from, to,
                version, reason, commandId), fields, false);
    }

    private void saveContact(TnaPrincipal actor, UUID id, AdminPersonnelTabCommand input, String reason, UUID commandId) {
        String action = "EMPLOYEE_PERSONNEL_CONTACT_UPDATE";
        commands.execute(actor, commandId, action, "EMPLOYEE", input.fingerprint(id, action, reason), reason, () -> {
            employees.requireEmployee(actor.tenantId(), id);
            var before = details.current(actor, id);
            checkVersion(input.version("detailsVersion"), before.expectedVersion());
            var changes = new PersonnelFieldChanges();
            long after = details.saveContact(actor, id, before, input.draft(), changes);
            return new OrgCommands.Change(id, new ContactAudit(before.expectedVersion()),
                    changes.state(Map.of("detailsVersion", after)));
        });
    }

    private void saveEntry(TnaPrincipal actor, UUID id, AdminPersonnelTabCommand input, String reason, UUID commandId) {
        Operation operation = input.operation();
        String kind = input.tab().name();
        Long version = input.version("detailsVersion");
        if (operation == Operation.DELETE) {
            details.revise(actor, id, input.uuid("recordId"),
                    new EntryForm(kind, null, null, null, null, version, reason, commandId), null, true);
            return;
        }
        String title;
        String detail = null;
        EntryFields fields = null;
        if (input.tab() == PersonnelTab.FAMILY) {
            title = familyTitle(input.text("relationship"));
            if (input.draft().containsKey("familyName") || input.draft().containsKey("familyBirthDate")) {
                var birthDate = input.date("familyBirthDate");
                if (birthDate != null && birthDate.isAfter(commands.today())) {
                    throw OrgException.invalid("가족 생년월일은 오늘 이전의 날짜로 입력해 주세요.");
                }
                fields = new EntryFields(requiredText(input.text("familyName"), 120, "가족 이름"),
                        birthDate, null, null, null);
            } else {
                Integer count = input.number("count", "인원");
                if (count == null || count < 1) throw OrgException.invalid("인원은 1명 이상으로 입력해 주세요.");
                detail = count + "명";
            }
        } else {
            title = input.text("title");
            String text = input.text("detail");
            detail = text == null || text.isBlank() ? null
                    : ENTRY_PREFIX + requiredText(text, 200 - ENTRY_PREFIX.length(), "상세");
            if (input.tab() == PersonnelTab.EDUCATION && (input.draft().containsKey("educationLevel")
                    || input.draft().containsKey("major") || input.draft().containsKey("educationStatus"))) {
                String major = input.text("major");
                fields = new EntryFields(null, null,
                        optionalChoice(input.text("educationLevel"), EDUCATION_LEVELS, "학력구분"),
                        major == null || major.isBlank() ? null : requiredText(major, 120, "전공"),
                        optionalChoice(input.text("educationStatus"), EDUCATION_STATUSES, "학적상태"));
            }
        }
        var form = new EntryForm(kind, title, detail, input.date("effectiveFrom"), input.date("effectiveTo"),
                version, reason, commandId);
        if (operation == Operation.CREATE) {
            details.append(actor, id, form, fields);
        } else {
            details.revise(actor, id, input.uuid("recordId"), form, fields, false);
        }
    }

    private static String familyTitle(String relationship) {
        return switch (Objects.requireNonNullElse(relationship, "")) {
            case "SPOUSE" -> "배우자";
            case "CHILD" -> "자녀";
            case "PARENT" -> "부모";
            case "OTHER" -> "기타";
            default -> throw OrgException.invalid("가족관계를 선택해 주세요.");
        };
    }

    private static String optionalText(String value, int limit, String label) {
        return value == null || value.isBlank() ? null : requiredText(value, limit, label);
    }

    private static String optionalChoice(String value, Set<String> options, String label) {
        if (value == null || value.isBlank()) return null;
        if (!options.contains(value)) throw OrgException.invalid(label + "를 확인해 주세요.");
        return value;
    }

    private record BasicAudit(long employeeVersion, long personnelVersion, long detailsVersion) { }
    private record ContactAudit(long detailsVersion) { }
}
