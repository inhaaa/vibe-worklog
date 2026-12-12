package kr.tna.org;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Controller
final class AdminPersonnelHistoryController {
    private static final int PAGE_SIZE = 50;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final OrgCommands commands;
    private final AdminPersonnelHistoryMapper history;
    private final PublicDemoIdentityGuard demo;

    AdminPersonnelHistoryController(OrgCommands commands, AdminPersonnelHistoryMapper history, PublicDemoIdentityGuard demo) {
        this.commands = commands;
        this.history = history;
        this.demo = demo;
    }

    @GetMapping("/admin/employees/personnel-history")
    ModelAndView index(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page) {
        if (demo.publicDemo()) throw OrgException.forbidden();
        if (page < 1) throw OrgException.invalid("페이지 범위가 올바르지 않습니다.");
        int offset = OrgCommands.offset(page - 1);
        String keyword = q.isBlank() ? "" : OrgCommands.requiredText(q, 120, "검색어");
        return commands.readShared(actor, () -> {
            var rows = history.list(actor.tenantId(), keyword, offset);
            return new ModelAndView("admin-personnel-history")
                    .addObject("rows", rows.stream().limit(PAGE_SIZE).map(AdminPersonnelHistoryController::project).toList())
                    .addObject("keyword", keyword).addObject("page", page)
                    .addObject("hasNext", rows.size() > PAGE_SIZE);
        });
    }

    private static Row project(AdminPersonnelHistoryMapper.Row row) {
        List<PersonnelFieldChanges.Field> fields = row.fieldsJson() == null ? List.of()
                : JSON.readValue(row.fieldsJson(), new TypeReference<List<PersonnelFieldChanges.Field>>() { });
        return new Row(row.id(), row.changedAt(), row.employeeId(), row.employeeNumber(), row.employeeName(),
                row.tab(), row.action(), row.actorName(), row.changeReason(), fields);
    }

    record Row(UUID id, Instant changedAt, UUID employeeId, String employeeNumber, String employeeName,
            String tab, String action, String actorName, String changeReason, List<PersonnelFieldChanges.Field> fields) { }
}
