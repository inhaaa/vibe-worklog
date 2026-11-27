package kr.tna.request;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.request.RequestData.RequestView;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;

/** 직원 '사외 근무 신청'. 결재선 미리보기는 /requests/route-preview?kind=OUTSIDE_WORK를 쓴다. 취소는 신청 상세에서 한다. */
@Controller
public class OutsideWorkController {
    public record Form(String kind, LocalDate from, LocalDate to, String reason, String routeToken, UUID commandId) {}
    public record Page(LocalDate today, List<RequestView> requests) {}
    private static final Set<String> KINDS = Set.of("OUTSIDE_WORK", "CANCEL_OUTSIDE_WORK");
    private final LeaveWorkflowService workflow;
    private final OrgCommands commands;

    public OutsideWorkController(LeaveWorkflowService workflow, OrgCommands commands) {
        this.workflow = workflow;
        this.commands = commands;
    }
    @GetMapping("/me/outside-work")
    ModelAndView employee(@AuthenticationPrincipal TnaPrincipal actor) {
        var rows = workflow.mine(actor).stream().filter(row -> KINDS.contains(row.kind())).limit(50).toList();
        return new ModelAndView("outside-work/employee").addObject("outsideWork", new Page(commands.today(), rows));
    }
    @PostMapping(value = "/me/outside-work/submit", consumes = "application/json")
    ResponseEntity<Map<String, UUID>> submit(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody Form form) {
        UUID id = workflow.submitOutsideWork(actor, form.kind(), form.from(), form.to(), form.reason(), form.routeToken(), form.commandId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("id", id));
    }
    @ExceptionHandler(OrgException.class)
    ResponseEntity<Map<String, String>> error(OrgException e) {
        return ResponseEntity.status(e.status()).cacheControl(CacheControl.noStore()).body(Map.of("message", e.getMessage()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalidInput() { return error(new OrgException(400, "근무 종류와 시작일·종료일을 확인해 주세요.")); }
}
