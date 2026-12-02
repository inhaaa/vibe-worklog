package kr.tna.org;

import java.util.Objects;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.stereotype.Service;

/** The company's single representative legal entity, saved through the audited organization command. */
@Service
public final class LegalEntityService {
    private static final String ACTION = "LEGAL_ENTITY_SAVE";
    private final LegalEntityMapper entities;
    private final OrgCommands commands;

    public LegalEntityService(LegalEntityMapper entities, OrgCommands commands) {
        this.entities = entities;
        this.commands = commands;
    }

    public LegalEntityMapper.Entity latest(TnaPrincipal actor) {
        return commands.read(actor, () -> entities.find(actor.tenantId()));
    }

    public void save(TnaPrincipal actor, Form form) {
        String name = OrgCommands.requiredText(form.name(), 120, "법인명");
        String businessNumber = businessNumber(form.businessNumber());
        String representative = form.representativeName() == null || form.representativeName().isBlank()
                ? null : OrgCommands.requiredText(form.representativeName(), 60, "대표자명");
        String reason = OrgCommands.requiredText(form.reason(), 500, "변경 사유");
        commands.execute(actor, form.commandId(), ACTION, "LEGAL_ENTITY",
                OrgCommands.fingerprint(ACTION, form.expectedVersion(), name, businessNumber, representative, reason), reason, () -> {
                    var before = entities.find(actor.tenantId());
                    // A first save expects no version; every later save expects the stored one.
                    if (!Objects.equals(before == null ? null : before.version(), form.expectedVersion())) {
                        throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
                    }
                    var after = new LegalEntityMapper.Entity(name, businessNumber, representative, before == null ? 0 : before.version());
                    if (before == null) entities.insert(actor.tenantId(), after, actor.accountId());
                    else if (entities.update(actor.tenantId(), after, actor.accountId()) != 1) {
                        throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
                    }
                    return new OrgCommands.Change(actor.tenantId(), before, entities.find(actor.tenantId()));
                });
    }

    static String businessNumber(String value) {
        if (value == null || value.isBlank()) return null;
        String digits = value.replaceAll("[\\s-]", "");
        if (!digits.matches("[0-9]{10}")) throw OrgException.invalid("사업자등록번호는 숫자 10자리로 입력해 주세요.");
        return digits.substring(0, 3) + "-" + digits.substring(3, 5) + "-" + digits.substring(5);
    }

    public record Form(UUID commandId, Long expectedVersion, String name, String businessNumber,
                       String representativeName, String reason) { }
}
