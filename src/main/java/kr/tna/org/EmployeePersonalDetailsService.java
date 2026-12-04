package kr.tna.org;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.EmployeePersonalDetailsData.*;
import org.springframework.stereotype.Service;

import static kr.tna.org.OrgCommands.*;

@Service
public final class EmployeePersonalDetailsService {
    private final EmployeePersonalDetailsMapper mapper;
    private final EmployeePersonnelMapper personnel;
    private final OrgCommands commands;
    private final BusinessCommands personal;
    private final PublicDemoIdentityGuard identityGuard;

    public EmployeePersonalDetailsService(EmployeePersonalDetailsMapper mapper, EmployeePersonnelMapper personnel,
            OrgCommands commands, BusinessCommands personal, PublicDemoIdentityGuard identityGuard) {
        this.mapper = mapper; this.personnel = personnel; this.commands = commands; this.personal = personal;
        this.identityGuard = identityGuard;
    }

    public View self(TnaPrincipal actor) {
        return personal.read(actor, () -> {
            personnel.lock(actor.tenantId());
            return load(actor, actor.employeeId(), false);
        });
    }

    public View get(TnaPrincipal actor, UUID employeeId) {
        return commands.read(actor, () -> {
            personnel.lock(actor.tenantId());
            return load(actor, employeeId, true);
        });
    }

    private View load(TnaPrincipal actor, UUID employeeId, boolean administrator) {
        requireEmployee(actor, employeeId);
        Form form = current(actor, employeeId);
        return new View(employeeId, form.expectedVersion(), form, form,
                mapper.entries(actor.tenantId(), employeeId),
                mapper.appointments(actor.tenantId(), employeeId, commands.today(), administrator),
                new EntryForm("FAMILY", "", "", commands.today(), null, form.expectedVersion(), "", UUID.randomUUID()));
    }

    private void requireEmployee(TnaPrincipal actor, UUID employeeId) {
        if (personnel.header(actor.tenantId(), employeeId, commands.today(), actor.authenticatedAt(), "") == null) {
            throw OrgException.notFound();
        }
    }

    public UUID update(TnaPrincipal actor, UUID employeeId, Form form) {
        identityGuard.requireMutable(actor, employeeId);
        requireAdminRole(actor);
        Form checked = validate(form);
        return commands.execute(actor, checked.commandId(), "EMPLOYEE_PERSONAL_DETAILS_UPDATE", "EMPLOYEE",
                fingerprint(employeeId, checked), checked.reason(), () -> {
                    requireEmployee(actor, employeeId);
                    var before = current(actor, employeeId);
                    long version = before.expectedVersion();
                    checkVersion(checked.expectedVersion(), version);
                    save(actor, employeeId, checked, version);
                    var changes = new PersonnelFieldChanges();
                    changes.details(before, checked);
                    return new Change(employeeId, new Audit(version, "BASIC"),
                            changes.state(Map.of("version", version + 1, "section", "BASIC")));
                });
    }

    private Form validate(Form form) {
        var checked = new Form(choice(form.admissionType(), Set.of("UNKNOWN", "NEW", "EXPERIENCED", "TRANSFER")),
                form.recognizedMonths(), date(form.groupJoinedOn()), text(form.englishName(), 120),
                choice(form.maritalStatus(), Set.of("UNKNOWN", "YES", "NO")), date(form.marriedOn()),
                choice(form.veteranStatus(), Set.of("UNKNOWN", "YES", "NO")),
                choice(form.disabilityStatus(), Set.of("UNKNOWN", "YES", "NO")),
                choice(form.militaryStatus(), Set.of("UNKNOWN", "COMPLETED", "EXEMPT", "PENDING", "NOT_APPLICABLE")),
                text(form.militaryBranch(), 60), text(form.mobilePhone(), 40), text(form.postalCode(), 20),
                text(form.address(), 200), text(form.addressDetail(), 200), text(form.contactEmail(), 254),
                form.expectedVersion(), requiredText(form.reason(), 500, "변경 사유"), form.commandId());
        if (checked.recognizedMonths() != null && (checked.recognizedMonths() < 0 || checked.recognizedMonths() > 1200)) {
            throw OrgException.invalid("인정경력은 0~1200개월로 입력해 주세요.");
        }
        if (checked.marriedOn() != null && (!"YES".equals(checked.maritalStatus()) || checked.marriedOn().isAfter(commands.today()))) {
            throw OrgException.invalid("결혼일자는 기혼인 경우 오늘 이전의 날짜로 입력해 주세요.");
        }
        return checked;
    }

    Form current(TnaPrincipal actor, UUID employeeId) {
        Form stored = mapper.stored(actor.tenantId(), employeeId);
        return copy(stored, stored == null ? 0 : stored.expectedVersion(), "", UUID.randomUUID());
    }

    long saveBasic(TnaPrincipal actor, UUID employeeId, Form before, Form input, PersonnelFieldChanges changes) {
        Form checked = validate(input);
        var after = new Form(checked.admissionType(), checked.recognizedMonths(), checked.groupJoinedOn(),
                checked.englishName(), checked.maritalStatus(), checked.marriedOn(), checked.veteranStatus(),
                checked.disabilityStatus(), checked.militaryStatus(), checked.militaryBranch(), before.mobilePhone(),
                before.postalCode(), before.address(), before.addressDetail(), before.contactEmail(),
                before.expectedVersion(), before.reason(), before.commandId());
        return saveIfChanged(actor, employeeId, before, after, changes);
    }

    long saveContact(TnaPrincipal actor, UUID employeeId, Form before, Map<String, String> draft, PersonnelFieldChanges changes) {
        var after = new Form(before.admissionType(), before.recognizedMonths(), before.groupJoinedOn(), before.englishName(),
                before.maritalStatus(), before.marriedOn(), before.veteranStatus(), before.disabilityStatus(),
                before.militaryStatus(), before.militaryBranch(),
                contact(draft, "mobilePhone", before.mobilePhone(), 40),
                contact(draft, "postalCode", before.postalCode(), 20), contact(draft, "address", before.address(), 200),
                contact(draft, "addressDetail", before.addressDetail(), 200),
                contact(draft, "contactEmail", before.contactEmail(), 254),
                before.expectedVersion(), before.reason(), before.commandId());
        return saveIfChanged(actor, employeeId, before, after, changes);
    }

    private long saveIfChanged(TnaPrincipal actor, UUID id, Form before, Form after, PersonnelFieldChanges changes) {
        long version = before.expectedVersion();
        if (before.equals(after)) return version;
        save(actor, id, after, version);
        changes.details(before, after);
        return version + 1;
    }

    private static String contact(Map<String, String> draft, String key, String current, int limit) {
        return draft.containsKey(key) ? text(draft.get(key), limit) : current;
    }

    public UUID append(TnaPrincipal actor, UUID employeeId, EntryForm form) {
        return append(actor, employeeId, form, null);
    }

    UUID append(TnaPrincipal actor, UUID employeeId, EntryForm form, EntryFields fields) {
        return changeEntry(actor, employeeId, null, form, fields, false, false);
    }

    UUID revise(TnaPrincipal actor, UUID employeeId, UUID recordId, EntryForm form, EntryFields fields, boolean deleted) {
        return changeEntry(actor, employeeId, recordId, form, fields, deleted, false);
    }

    UUID saveBatchEntry(TnaPrincipal actor, UUID employeeId, UUID recordId, EntryForm form, EntryFields fields, boolean deleted) {
        return changeEntry(actor, employeeId, recordId, form, fields, deleted, true);
    }

    Entry currentEntry(TnaPrincipal actor, UUID employeeId, UUID recordId, String kind) {
        Entry entry = mapper.currentEntry(actor.tenantId(), employeeId, recordId, kind);
        if (entry == null) throw OrgException.notFound();
        return entry;
    }

    private UUID changeEntry(TnaPrincipal actor, UUID employeeId, UUID recordId, EntryForm form, EntryFields fields,
            boolean deleted, boolean batch) {
        identityGuard.requireMutable(actor, employeeId);
        requireAdminRole(actor);
        EntryForm checked = deleted ? form : validateEntry(form, fields, batch);
        String action = recordId == null ? "EMPLOYEE_PERSONAL_ENTRY_APPEND"
                : deleted ? "EMPLOYEE_PERSONAL_ENTRY_DELETE" : "EMPLOYEE_PERSONAL_ENTRY_UPDATE";
        return commands.execute(actor, checked.commandId(), action, "EMPLOYEE",
                entryFingerprint(employeeId, recordId, checked, fields), checked.reason(), () -> {
                    requireEmployee(actor, employeeId);
                    Form current = current(actor, employeeId);
                    long version = current.expectedVersion();
                    checkVersion(checked.expectedVersion(), version);
                    Entry before = recordId == null ? null : currentEntry(actor, employeeId, recordId, checked.kind());
                    EntryForm revision = deleted ? new EntryForm(before.kind(), before.title(), null,
                            before.effectiveFrom(), before.effectiveTo(), checked.expectedVersion(), checked.reason(),
                            checked.commandId()) : batch ? checked : resolveEntry(checked, fields, before);
                    EntryFields revisionFields = fields;
                    if (deleted) revisionFields = EntryFields.EMPTY;
                    else if (fields == null) revisionFields = before == null ? EntryFields.EMPTY : before.fields();
                    save(actor, employeeId, current, version);
                    UUID nextId = UUID.randomUUID();
                    if (mapper.writeEntry(actor.tenantId(), employeeId, nextId, revision, version + 1,
                            actor.accountId(), recordId, deleted, revisionFields) != 1) {
                        throw OrgException.conflict("인사 이력을 저장하지 못했습니다. 최신 내용을 확인해 주세요.");
                    }
                    var after = deleted ? null : new Entry(nextId, revision.kind(), revision.title(), revision.detail(),
                            revision.effectiveFrom(), revision.effectiveTo(), version + 1, revisionFields.familyName(),
                            revisionFields.familyBirthDate(), revisionFields.educationLevel(), revisionFields.major(),
                            revisionFields.educationStatus());
                    var changes = new PersonnelFieldChanges();
                    changes.entry(before, after);
                    Object auditBefore = before == null ? new Audit(version, checked.kind())
                            : new EntryAudit(version, checked.kind(), recordId);
                    return new Change(employeeId, auditBefore, changes.state(Map.of("version", version + 1,
                            "section", checked.kind(), "entryId", nextId)));
                });
    }

    private static String entryFingerprint(UUID employeeId, UUID recordId, EntryForm form, EntryFields fields) {
        String original = recordId == null ? fingerprint(employeeId, form) : fingerprint(employeeId, recordId, form);
        // 가족 이름과 생년월일은 감사에 남는 입력 지문에서 제외한다.
        return fields == null ? original : fingerprint(original, fields.familyName() != null,
                fields.educationLevel(), fields.major(), fields.educationStatus());
    }

    private EntryForm resolveEntry(EntryForm checked, EntryFields fields, Entry before) {
        if (fields == null) return checked;
        LocalDate from = checked.effectiveFrom();
        LocalDate to = checked.effectiveTo();
        if (from == null) {
            from = before == null ? commands.today() : before.effectiveFrom();
            if (to == null && before != null) to = before.effectiveTo();
        }
        if (from != null && to != null && to.isBefore(from)) throw OrgException.invalid("적용 시작일과 종료일을 확인해 주세요.");
        String detail = checked.detail();
        if (detail == null && before != null && ("EDUCATION".equals(checked.kind())
                || fields.familyName() != null && checked.title().equals(before.title())
                    && before.detail() != null && before.detail().matches("[1-9][0-9]{0,9}명"))) {
            detail = before.detail();
        }
        return new EntryForm(checked.kind(), checked.title(), detail, from, to, checked.expectedVersion(),
                checked.reason(), checked.commandId());
    }

    private static EntryForm validateEntry(EntryForm form, EntryFields fields, boolean batch) {
        String kind = choice(form.kind(), Set.of("FAMILY", "EDUCATION", "QUALIFICATION", "LANGUAGE"));
        var checked = new EntryForm(kind, requiredText(form.title(), 120, "항목명"), text(form.detail(), 200),
                date(form.effectiveFrom()), date(form.effectiveTo()), form.expectedVersion(),
                requiredText(form.reason(), 500, "변경 사유"), form.commandId());
        if (!batch && checked.effectiveFrom() == null && (fields == null || fields.familyName() == null)
                || checked.effectiveFrom() != null && checked.effectiveTo() != null
                    && checked.effectiveTo().isBefore(checked.effectiveFrom())) {
            throw OrgException.invalid("적용 시작일과 종료일을 확인해 주세요.");
        }
        return checked;
    }

    private void save(TnaPrincipal actor, UUID employeeId, Form form, long version) {
        if (mapper.save(actor.tenantId(), employeeId, form, version + 1, version, actor.accountId()) != 1) {
            throw OrgException.conflict("다른 인사정보가 저장되었습니다. 최신 정보를 확인해 주세요.");
        }
    }
    private static void requireAdminRole(TnaPrincipal actor) {
        if (actor == null || !actor.roles().contains("ATTENDANCE_ADMIN")) throw OrgException.forbidden();
    }
    private static Form copy(Form f, long version, String reason, UUID commandId) {
        if (f == null) return new Form("UNKNOWN", null, null, null, "UNKNOWN", null, "UNKNOWN", "UNKNOWN",
                "UNKNOWN", null, null, null, null, null, null, version, reason, commandId);
        return new Form(f.admissionType(), f.recognizedMonths(), f.groupJoinedOn(), f.englishName(), f.maritalStatus(),
                f.marriedOn(), f.veteranStatus(), f.disabilityStatus(), f.militaryStatus(), f.militaryBranch(),
                f.mobilePhone(), f.postalCode(), f.address(), f.addressDetail(), f.contactEmail(), version, reason, commandId);
    }
    private static String choice(String value, Set<String> allowed) {
        String selected = value == null || value.isBlank() ? "UNKNOWN" : value;
        if (!allowed.contains(selected)) throw OrgException.invalid("선택한 인사 항목을 확인해 주세요.");
        return selected;
    }
    private static String text(String value, int limit) { return value == null || value.isBlank() ? null : requiredText(value, limit, "입력값"); }
    private static LocalDate date(LocalDate value) {
        if (value != null && (value.getYear() < 1 || value.getYear() > 9999)) throw OrgException.invalid("올바른 날짜를 입력해 주세요.");
        return value;
    }
    private record Audit(long version, String section) { }
    private record EntryAudit(long version, String section, UUID entryId) { }
}
