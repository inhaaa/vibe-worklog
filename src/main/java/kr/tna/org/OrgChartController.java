package kr.tna.org;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/** 조직도관리: 시작일별 조직도 버전의 조회·생성·삭제·편집 */
@Controller
public class OrgChartController {
    static final String PATH = "/admin/organization-chart";
    private static final Set<String> SAVE_PARAMETERS = Set.of("commandId", "reason", "rows", "expectedVersion", "_csrf");
    private final OrgChartService charts;

    public OrgChartController(OrgChartService charts) { this.charts = charts; }

    @GetMapping(PATH)
    ModelAndView view(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) UUID versionId) {
        return page(charts.view(actor, versionId, null, List.of(), null));
    }

    @PostMapping(PATH)
    ModelAndView create(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam UUID commandId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate validFrom,
            @RequestParam(defaultValue = "") String name, @RequestParam(defaultValue = "") String reason) {
        var form = new OrgChartService.CreateForm(commandId, validFrom, name, reason);
        try {
            return redirect(PATH + "?versionId=" + charts.create(actor, form));
        } catch (OrgException error) {
            if (error.status() != 409 && error.status() != 422) throw error;
            return failed(page(charts.view(actor, null, null, List.of(), form)), error);
        }
    }

    @PostMapping(PATH + "/{id}/delete")
    ModelAndView delete(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @RequestParam UUID commandId,
            @RequestParam Long expectedVersion, @RequestParam(defaultValue = "") String reason) {
        try {
            charts.delete(actor, id, expectedVersion, commandId, reason);
            return redirect(PATH);
        } catch (OrgException error) {
            if (error.status() != 409 && error.status() != 422) throw error;
            return failed(page(charts.view(actor, id, null, List.of(), null)), error);
        }
    }

    @PostMapping(PATH + "/{id}/bulk")
    ModelAndView save(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, HttpServletRequest request) {
        request.getParameterMap().forEach((key, values) -> {
            if (!SAVE_PARAMETERS.contains(key) || values.length != 1) throw malformed();
        });
        UUID commandId;
        Long expectedVersion;
        try {
            commandId = UUID.fromString(String.valueOf(request.getParameter("commandId")));
            expectedVersion = Long.valueOf(String.valueOf(request.getParameter("expectedVersion")));
        } catch (IllegalArgumentException invalid) { throw malformed(); }
        String reason = request.getParameter("reason") == null ? "" : request.getParameter("reason");
        var form = new BulkData.Form<>(commandId, reason, List.copyOf(OrgBulkController.organizationRows(request)));
        try {
            charts.save(actor, id, expectedVersion, form);
            return redirect(PATH + "?versionId=" + id + "&saved");
        } catch (OrgException error) {
            if (error.status() != 409 && error.status() != 422) throw error;
            var errors = error instanceof BulkException bulk ? bulk.errors() : List.of(new BulkData.FieldError("", "rows", error.getMessage()));
            return failed(page(charts.view(actor, id, form, errors, null)), error);
        }
    }

    private static ModelAndView page(OrgChartService.ChartView view) {
        return new ModelAndView("org/organization-chart").addObject("organizationChart", view);
    }

    private static ModelAndView failed(ModelAndView page, OrgException error) {
        page.addObject("error", error.getMessage());
        page.setStatus(HttpStatusCode.valueOf(error.status()));
        return page;
    }

    private static ModelAndView redirect(String path) {
        var view = new RedirectView(path, true);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }

    private static OrgException malformed() { return new OrgException(400, "행의 필드·식별자·버전 입력 형식을 확인해 주세요."); }
}
