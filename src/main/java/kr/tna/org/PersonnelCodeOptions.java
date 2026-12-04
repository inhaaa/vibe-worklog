package kr.tna.org;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PersonnelCodeOptions {
    private PersonnelCodeOptions() { }

    record Option(String code, String name) { }

    private static final Map<String, String> LABELS = Map.of("gradeName", "직급", "positionName", "직책", "jobName", "직무");

    static Map<String, List<Option>> group(List<PersonnelCategoryMapper.ScopedCode> codes) {
        var byField = new LinkedHashMap<String, LinkedHashMap<String, Option>>();
        LABELS.keySet().forEach(field -> byField.put(field, new LinkedHashMap<>()));
        for (var code : codes) {
            byField.get(code.field()).putIfAbsent(code.name(), new Option(code.code(), code.name()));
        }
        var options = new LinkedHashMap<String, List<Option>>();
        byField.forEach((field, fieldOptions) -> options.put(field, List.copyOf(fieldOptions.values())));
        return Map.copyOf(options);
    }

    static void validate(Map<String, List<Option>> options, Map<String, String> fields, EmployeePersonnelData.Stored before) {
        requireSelection(options, fields, "gradeName", before == null ? null : before.gradeName());
        requireSelection(options, fields, "positionName", before == null ? null : before.positionName());
        requireSelection(options, fields, "jobName", before == null ? null : before.jobName());
    }

    private static void requireSelection(Map<String, List<Option>> options, Map<String, String> fields, String field, String current) {
        String proposed = fields.get(field);
        if (proposed == null || proposed.isBlank()) return;
        String selected = proposed.strip();
        // 기존에 저장한 명칭이 현재 선택 목록에 없어도 그대로 유지할 수 있다.
        if (current != null && selected.equals(current.strip())) return;
        if (options.get(field).stream().noneMatch(option -> option.name().equals(selected))) {
            throw OrgException.invalid("jobName".equals(field) ? "사용 중인 직무를 선택해 주세요."
                    : LABELS.get(field) + "은(는) 사용 가능한 공통코드를 선택해 주세요.");
        }
    }
}
