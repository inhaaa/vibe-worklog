package kr.tna.org;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

record AdminPersonnelBatch(UUID commandId, Long employeeVersion, Long personnelVersion, Long detailsVersion,
        String changeReason, List<Requested> changes) {
    enum Operation { UPSERT, DELETE }

    record Requested(String tab, UUID recordId, Operation operation, Map<String, String> fields) { }

    record Edit(PersonnelTab tab, UUID recordId, Operation operation, Map<String, String> fields) { }

    private static final Set<String> PRIVATE_FIELDS = Set.of("birthDate", "familyName", "familyBirthDate", "photoData");

    String reason() {
        return reason(changeReason);
    }

    static String reason(String changeReason) {
        return changeReason == null || changeReason.isBlank() ? "인사정보 일괄 수정"
                : OrgCommands.requiredText(changeReason, 500, "변경 사유");
    }

    List<Edit> edits() {
        if (changes == null || changes.isEmpty() || changes.size() > 50) {
            throw OrgException.invalid("변경할 항목을 1~50개 선택해 주세요.");
        }
        var singletonTabs = new HashSet<PersonnelTab>();
        var records = new HashSet<UUID>();
        return changes.stream().map(change -> {
            if (change == null || change.operation() == null) throw OrgException.invalid("변경 유형을 확인해 주세요.");
            PersonnelTab tab = PersonnelTab.parse(change.tab());
            if (!AdminPersonnelTabCommand.editable(tab)) throw OrgException.forbidden();
            boolean singleton = tab == PersonnelTab.BASIC || tab == PersonnelTab.CONTACT;
            if (singleton && change.operation() == Operation.DELETE) {
                throw OrgException.invalid("기본사항과 주소·연락처는 항목별로 수정해 주세요.");
            }
            if (singleton && (change.recordId() != null || !singletonTabs.add(tab))
                    || !singleton && (change.recordId() != null && !records.add(change.recordId())
                        || change.recordId() == null && change.operation() == Operation.DELETE)) {
                throw OrgException.invalid("변경할 항목과 중복된 행을 확인해 주세요.");
            }
            return new Edit(tab, change.recordId(), change.operation(), normalizeFields(tab, change.fields()));
        }).toList();
    }

    static Map<String, String> normalizeFields(PersonnelTab tab, Map<String, String> input) {
        var fields = new TreeMap<String, String>();
        if (input != null) input.forEach((name, value) -> {
            if (!AdminPersonnelTabCommand.writableField(tab, name)) {
                throw OrgException.invalid("선택한 탭에서 수정할 수 있는 항목을 확인해 주세요.");
            }
            fields.put(name, value == null ? "" : value);
        });
        return Map.copyOf(fields);
    }

    String fingerprint(UUID employeeId, String reason, List<Edit> edits) {
        var parts = new ArrayList<Object>();
        parts.add(employeeId);
        parts.add(employeeVersion);
        parts.add(personnelVersion);
        parts.add(detailsVersion);
        parts.add(reason);
        for (Edit edit : edits) appendFingerprint(parts, edit);
        return OrgCommands.fingerprint(parts.toArray());
    }

    static void appendFingerprint(List<Object> parts, Edit edit) {
        var fields = new TreeMap<>(edit.fields());
        parts.add(edit.tab());
        parts.add(edit.operation());
        parts.add(edit.recordId());
        parts.add(fields.size());
        fields.forEach((name, value) -> {
            parts.add(name);
            // 생년월일처럼 추정하기 쉬운 개인 값은 감사 지문에 남기지 않는다.
            parts.add(PRIVATE_FIELDS.contains(name) ? !value.isBlank() : value);
        });
    }
}
