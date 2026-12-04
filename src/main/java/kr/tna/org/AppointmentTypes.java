package kr.tna.org;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import static kr.tna.org.OrgCommands.*;

@Service
public final class AppointmentTypes {
    public static final class Type {
        public static final String HIRE = "HIRE";
        public static final String TRANSFER = "TRANSFER";
        public static final String JOB_CHANGE = "JOB_CHANGE";

        private Type() { }
    }

    public enum Phase { APPOINTMENT }
    public enum Mode { REQUIRED, OPTIONAL }

    public record Field(String key, String label, Phase phase, List<String> types, List<String> fixedFor) { }
    public record Policy(String code, String label, long version, Map<String, Mode> fields) { }
    public record Settings(List<Policy> types, List<Field> catalog, boolean publicDemo, UUID codeGroupId) { }
    public record Update(Long expectedVersion, UUID commandId, Map<String, Mode> fields) { }
    public record TypeUpdate(String code, Long expectedVersion, Map<String, Mode> fields) { }
    public record BatchUpdate(UUID commandId, List<TypeUpdate> types) { }

    private static final List<String> BUILT_IN = List.of(Type.HIRE, Type.TRANSFER, Type.JOB_CHANGE);
    private static final Comparator<String> TYPE_ORDER = Comparator
            .comparingInt((String code) -> BUILT_IN.contains(code) ? BUILT_IN.indexOf(code) : BUILT_IN.size())
            .thenComparing(Comparator.naturalOrder());
    private static final List<String> LEGACY_HIRING_KEYS = List.of("displayName", "joinedOn", "birthDate",
            "leftOn", "englishName", "hireType", "groupJoinedOn", "recognizedCareerMonths");
    private static final List<Field> CATALOG = List.of(
            new Field("organizationId", "조직", Phase.APPOINTMENT, BUILT_IN, List.of(Type.HIRE, Type.TRANSFER)),
            new Field("scheduleVersionId", "근무 기준", Phase.APPOINTMENT, List.of(Type.HIRE), List.of(Type.HIRE)),
            new Field("gradeName", "직급", Phase.APPOINTMENT, BUILT_IN, List.of()),
            new Field("positionName", "직책", Phase.APPOINTMENT, BUILT_IN, List.of()),
            new Field("jobName", "직무", Phase.APPOINTMENT, BUILT_IN, List.of(Type.JOB_CHANGE)));

    private final OrgCommands commands;
    private final AppointmentMapper mapper;
    private final boolean publicDemo;
    private final JsonMapper json = JsonMapper.builder().build();

    AppointmentTypes(OrgCommands commands, AppointmentMapper mapper, Environment environment) {
        this.commands = commands;
        this.mapper = mapper;
        this.publicDemo = environment.matchesProfiles("public-demo");
    }

    public Settings view(TnaPrincipal actor) {
        return commands.readShared(actor, () -> {
            UUID tenant = actor.tenantId();
            var policies = list(tenant);
            var catalog = CATALOG.stream().map(field -> new Field(field.key(), field.label(), field.phase(),
                    policies.stream().map(Policy::code).filter(code -> supports(field, code)).toList(),
                    field.fixedFor())).toList();
            return new Settings(policies, catalog, publicDemo, mapper.codeGroup(tenant));
        });
    }

    public Settings update(TnaPrincipal actor, String type, Update input) {
        if (publicDemo) throw OrgException.forbidden();
        var fields = checkPolicy(type, appointmentFields(type, input.fields()));
        // Match the old command fingerprint on a retry of the single-type API.
        var legacyFormat = new LinkedHashMap<String, Mode>();
        if (Type.HIRE.equals(type)) {
            for (String key : LEGACY_HIRING_KEYS) {
                if (input.fields().containsKey(key)) legacyFormat.put(key, input.fields().get(key));
            }
        }
        legacyFormat.putAll(fields);
        String action = "APPOINTMENT_TYPE_UPDATE";
        String reason = "발령구분 입력 항목 변경";
        commands.execute(actor, input.commandId(), action, "APPOINTMENT_TYPE",
                fingerprint(type, input.expectedVersion(), json.writeValueAsString(legacyFormat)), reason, () -> {
                    var before = policy(actor.tenantId(), type);
                    checkVersion(input.expectedVersion(), before.version());
                    UUID target = UUID.nameUUIDFromBytes(type.getBytes(StandardCharsets.UTF_8));
                    return new Change(target, before, savePolicy(actor, before, fields));
                });
        return view(actor);
    }

    public Settings updateBatch(TnaPrincipal actor, BatchUpdate input) {
        if (publicDemo) throw OrgException.forbidden();
        if (input.types() == null || input.types().isEmpty()) {
            throw OrgException.invalid("저장할 발령구분을 선택해 주세요.");
        }
        var updates = new TreeMap<String, TypeUpdate>(TYPE_ORDER);
        for (var row : input.types()) {
            if (row == null || row.code() == null || row.code().isBlank() || row.code().length() > 40 || updates.containsKey(row.code())) {
                throw OrgException.invalid("저장할 발령구분을 확인해 주세요.");
            }
            updates.put(row.code(), new TypeUpdate(row.code(), row.expectedVersion(), checkPolicy(row.code(), row.fields())));
        }
        commands.execute(actor, input.commandId(), "APPOINTMENT_TYPE_BATCH_UPDATE", "APPOINTMENT_TYPE",
                fingerprint(json.writeValueAsString(updates.values())), "발령구분 입력 항목 변경", () -> {
                    var before = new ArrayList<Policy>();
                    for (var row : updates.values()) {
                        var current = policy(actor.tenantId(), row.code());
                        checkVersion(row.expectedVersion(), current.version());
                        if (!current.fields().equals(row.fields())) before.add(current);
                    }
                    var after = before.stream()
                            .map(current -> savePolicy(actor, current, updates.get(current.code()).fields())).toList();
                    return new Change(input.commandId(), before, after);
                });
        return view(actor);
    }

    private Policy savePolicy(TnaPrincipal actor, Policy before, Map<String, Mode> fields) {
        var code = before.code();
        if (mapper.savePolicy(actor.tenantId(), code, json.writeValueAsString(fields), before.version(), actor.accountId()) != 1) {
            throw OrgException.conflict("입력 항목 설정이 변경되었습니다. 다시 조회해 주세요.");
        }
        return new Policy(code, before.label(), before.version() + 1, fields);
    }

    List<Policy> list(UUID tenant) {
        var policies = new LinkedHashMap<String, AppointmentMapper.StoredPolicy>();
        mapper.policies(tenant).forEach(row -> policies.put(row.code(), row));
        return mapper.activeTypes(tenant).stream().map(type -> decode(type, policies.get(type.code()))).toList();
    }

    Policy policy(UUID tenant, String type) {
        var code = mapper.activeTypes(tenant).stream().filter(row -> row.code().equals(type)).findFirst()
                .orElseThrow(() -> OrgException.invalid("사용 가능한 발령구분을 선택해 주세요."));
        return decode(code, mapper.policy(tenant, type));
    }

    private Policy decode(AppointmentMapper.CodeType code, AppointmentMapper.StoredPolicy stored) {
        String type = code.code();
        if (stored == null) return new Policy(type, code.label(), 0, defaults(type));
        var fields = json.readValue(stored.fields(), new TypeReference<Map<String, Mode>>() { });
        return new Policy(type, code.label(), stored.version(), checkPolicy(type, appointmentFields(type, fields)));
    }

    private static boolean supports(Field field, String type) {
        return !field.key().equals("scheduleVersionId") || Type.HIRE.equals(type);
    }

    private static Map<String, Mode> appointmentFields(String type, Map<String, Mode> fields) {
        if (!Type.HIRE.equals(type) || fields == null) return fields;
        var filtered = new LinkedHashMap<>(fields);
        LEGACY_HIRING_KEYS.forEach(filtered::remove);
        return filtered;
    }

    static Map<String, Mode> defaults(String type) {
        var fields = new LinkedHashMap<String, Mode>();
        for (var field : CATALOG) {
            if (field.fixedFor().contains(type)) fields.put(field.key(), Mode.REQUIRED);
            else if (Type.HIRE.equals(type) && supports(field, type)) fields.put(field.key(), Mode.OPTIONAL);
        }
        return fields;
    }

    static Map<String, Mode> checkPolicy(String type, Map<String, Mode> fields) {
        if (fields == null || fields.size() > CATALOG.size()) throw OrgException.invalid("발령 입력 항목을 확인해 주세요.");
        var checked = new LinkedHashMap<String, Mode>();
        for (var field : CATALOG) {
            if (field.fixedFor().contains(type) && fields.get(field.key()) != Mode.REQUIRED) {
                throw OrgException.invalid(field.label() + "은(는) 이 발령구분의 필수 항목입니다.");
            }
            if (supports(field, type) && fields.get(field.key()) != null) {
                checked.put(field.key(), fields.get(field.key()));
            }
        }
        if (checked.size() != fields.size()) throw OrgException.invalid("이 발령구분에서 사용할 수 없는 항목입니다.");
        return checked;
    }

    static void validateFields(Map<String, Mode> policy, Map<String, ?> values) {
        for (var field : CATALOG) {
            Object value = values.get(field.key());
            boolean present = value != null && (!(value instanceof String s) || !s.isBlank());
            Mode mode = policy.get(field.key());
            if (mode == Mode.REQUIRED && !present) throw OrgException.invalid(field.label() + "을(를) 입력해 주세요.");
            if (mode == null && present) throw OrgException.invalid(field.label() + "은(는) 이 발령구분의 입력 항목이 아닙니다.");
        }
    }

}
