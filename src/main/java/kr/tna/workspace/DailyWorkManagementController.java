package kr.tna.workspace;

import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

@Controller
public final class DailyWorkManagementController {
    private final DailyWorkManagementQueries queries;

    public DailyWorkManagementController(DailyWorkManagementQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/admin/attendance/daily")
    ModelAndView daily(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) String date,
            @RequestParam(required = false) UUID organizationId, @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page) {
        return new ModelAndView("worktime/daily-management")
                .addObject("dailyWorkManagement", queries.read(actor, date, organizationId, q, page));
    }
}
