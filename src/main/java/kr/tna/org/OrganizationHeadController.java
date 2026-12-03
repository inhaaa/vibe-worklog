package kr.tna.org;

import jakarta.servlet.http.HttpServletRequest;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrganizationHeadData.HeadCommand;
import kr.tna.org.OrganizationHeadData.HeadForm;
import kr.tna.org.OrganizationHeadData.HeadSheetDraft;
import kr.tna.org.OrganizationHeadData.HeadSheetForm;
import kr.tna.org.OrganizationHeadData.HeadSheetRow;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Controller
public final class OrganizationHeadController {
    private static final String WORKSPACE = "organizations";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> SHEET_PARAMETERS = Set.of("commandId", "organizationId", "expectedVersion", "reason", "rows", "_csrf");
    private static final Set<String> SHEET_FIELDS = Set.of("clientRowId", "id", "operation", "employeeId", "validFrom", "lastDay");
    private final OrganizationHeadService service;
    private final OrgAdminController pages;

    public OrganizationHeadController(OrganizationHeadService service, OrgAdminController pages) {
        this.service = service; this.pages = pages;
    }

    @GetMapping("/admin/organization-heads")
    ModelAndView management(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) UUID organizationId,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean chart,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "false") boolean saved) {
        if (chart) return chart(actor, organizationId, q, page).addObject("headSaved", saved);
        return page(actor, organizationId, q, null);
    }

    @PostMapping("/admin/organization-heads")
    ModelAndView set(@AuthenticationPrincipal TnaPrincipal actor, @ModelAttribute HeadForm form, BindingResult binding,
            @RequestParam(defaultValue = "") String q) {
        check(binding);
        return submit(() -> service.set(actor, form), () -> page(actor, form.organizationId(), q, form));
    }

    @PostMapping("/admin/organization-heads/end")
    ModelAndView end(@AuthenticationPrincipal TnaPrincipal actor, @ModelAttribute HeadForm form, BindingResult binding,
            @RequestParam(defaultValue = "") String q) {
        check(binding);
        return submit(() -> service.end(actor, form), () -> page(actor, form.organizationId(), q, form));
    }

    @GetMapping("/company/organizations")
    ModelAndView tree(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) UUID organizationId,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page) {
        var view = service.tree(actor, organizationId, q, page);
        boolean canManage = actor.roles().contains("ATTENDANCE_ADMIN");
        var model = new ModelAndView("company/organizations").addObject("companyOrganizations", view)
                .addObject("headManagementAllowed", canManage);
        if (canManage && view.organizationId() != null) model.addObject("headOverview", service.overview(actor, view.organizationId()));
        return model;
    }

    @PostMapping("/admin/organization-heads/commands")
    ModelAndView command(@AuthenticationPrincipal TnaPrincipal actor, @ModelAttribute HeadCommand form, BindingResult binding,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "SAVE") CommandIntent intent, @RequestParam(defaultValue = "") String view) {
        check(binding);
        if (!view.isEmpty() && !view.equals(WORKSPACE)) throw new OrgException(400, "돌아갈 화면을 확인해 주세요.");
        boolean workspace = view.equals(WORKSPACE);
        // Validate navigation before changing data so a successful command always has a valid destination.
        OrgCommands.offset(page);
        String memberQuery = q.isBlank() ? "" : OrgCommands.requiredText(q, 100, "검색어");
        try {
            if (intent == CommandIntent.PREVIEW) {
                var preview = service.preview(actor, form);
                return (workspace ? workspace(actor, form.organizationId()) : chart(actor, form.organizationId(), memberQuery, page))
                        .addObject("headCommand", form).addObject("headPreview", preview);
            }
            UUID organizationId = service.command(actor, form);
            var redirect = new RedirectView(workspace ? workspaceUrl(organizationId, true) : chartUrl(organizationId, memberQuery, page, true), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException error) {
            if ((error.status() != 409 && error.status() != 422) || form.organizationId() == null) throw error;
            var failed = (workspace ? workspace(actor, form.organizationId()) : chart(actor, form.organizationId(), memberQuery, page))
                    .addObject("headCommand", form).addObject("headError", error.getMessage()).addObject("headConflict", error.status() == 409);
            failed.setStatus(HttpStatusCode.valueOf(error.status()));
            return failed;
        }
    }

    @PostMapping("/admin/organization-heads/sheet")
    ModelAndView sheet(@AuthenticationPrincipal TnaPrincipal actor, HttpServletRequest request) {
        var form = sheetForm(request);
        try {
            var redirect = new RedirectView(workspaceUrl(service.sheet(actor, form), true), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException error) {
            if (error.status() != 409 && error.status() != 422) throw error;
            var errors = error instanceof BulkException bulk ? bulk.errors()
                    : List.of(new BulkData.FieldError("", "rows", error.getMessage()));
            var page = pages.organizationWorkspace(actor, form.organizationId())
                    .addObject("headSheet", new HeadSheetDraft(form.organizationId(), form.commandId(), form.reason(), form.rows(), errors))
                    .addObject("error", error.getMessage());
            page.setStatus(HttpStatusCode.valueOf(error.status()));
            return page;
        }
    }

    private static HeadSheetForm sheetForm(HttpServletRequest request) {
        request.getParameterMap().forEach((key, values) -> {
            if (!SHEET_PARAMETERS.contains(key) || values.length != 1) throw malformed();
        });
        try {
            String raw = parameter(request, "rows");
            if (raw.length() > 100_000) throw malformed();
            JsonNode nodes = JSON.readTree(raw);
            if (nodes == null || !nodes.isArray() || nodes.size() > 50) throw malformed();
            var rows = new ArrayList<HeadSheetRow>();
            for (JsonNode node : nodes) {
                if (!node.isObject()) throw malformed();
                for (String field : node.propertyNames()) if (!SHEET_FIELDS.contains(field)) throw malformed();
                String clientRowId = text(node, "clientRowId");
                if (!UUID.fromString(clientRowId).toString().equals(clientRowId)) throw malformed();
                var operation = BulkData.Operation.valueOf(text(node, "operation"));
                UUID id = uuid(text(node, "id"));
                if ((operation == BulkData.Operation.CREATE) != (id == null)) throw malformed();
                rows.add(new HeadSheetRow(clientRowId, id, operation, uuid(text(node, "employeeId")),
                        date(text(node, "validFrom")), date(text(node, "lastDay"))));
            }
            return new HeadSheetForm(UUID.fromString(parameter(request, "commandId")),
                    UUID.fromString(parameter(request, "organizationId")), Long.valueOf(parameter(request, "expectedVersion")),
                    parameter(request, "reason"), List.copyOf(rows));
        } catch (IllegalArgumentException | DateTimeException | JacksonException invalid) { throw malformed(); }
    }

    private static String parameter(HttpServletRequest request, String name) {
        String value = request.getParameter(name);
        return value == null ? "" : value;
    }
    private static String text(JsonNode row, String field) {
        JsonNode value = row.get(field);
        if (value == null || value.isNull()) return "";
        if (!value.isString()) throw malformed();
        return value.asString();
    }
    private static UUID uuid(String value) { return value.isEmpty() ? null : UUID.fromString(value); }
    private static LocalDate date(String value) { return value.isEmpty() ? null : LocalDate.parse(value); }
    private static OrgException malformed() { return new OrgException(400, "조직장 행의 필드·식별자·날짜·버전 입력 형식을 확인해 주세요."); }

    private ModelAndView chart(TnaPrincipal actor, UUID organizationId, String q, int page) {
        var model = tree(actor, organizationId, q, page);
        var company = (OrganizationHeadData.CompanyView) model.getModel().get("companyOrganizations");
        return model.addObject("organizationHeads", service.management(actor, company.organizationId(), "", null))
                .addObject("headChartUrl", chartUrl(company.organizationId(), company.q(), page, false));
    }

    private ModelAndView workspace(TnaPrincipal actor, UUID organizationId) {
        return pages.organizationWorkspace(actor, organizationId).addObject("headChartUrl", workspaceUrl(organizationId, false));
    }

    private static String workspaceUrl(UUID organization, boolean saved) {
        var url = UriComponentsBuilder.fromPath("/admin/organizations").queryParam("organizationId", organization);
        if (saved) url.queryParam("headSaved", true);
        return url.encode().toUriString();
    }

    private static String chartUrl(UUID organization, String q, int page, boolean saved) {
        var url = UriComponentsBuilder.fromPath("/admin/organization-heads").queryParam("chart", true)
                .queryParam("organizationId", organization).queryParam("q", "{query}").queryParam("page", page);
        if (saved) url.queryParam("saved", true);
        return url.encode().buildAndExpand(q).toUriString();
    }

    enum CommandIntent { PREVIEW, SAVE }

    private ModelAndView page(TnaPrincipal actor, UUID organizationId, String q, HeadForm form) {
        return new ModelAndView("org/organization-heads").addObject("organizationHeads", service.management(actor, organizationId, q, form));
    }

    private static ModelAndView submit(Supplier<UUID> action, Supplier<ModelAndView> invalid) {
        try {
            var redirect = new RedirectView("/admin/organization-heads?organizationId=" + action.get(), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException error) {
            if (error.status() != 409 && error.status() != 422) throw error;
            var view = invalid.get().addObject("error", error.getMessage());
            view.setStatus(HttpStatusCode.valueOf(error.status()));
            return view;
        }
    }

    private static void check(BindingResult binding) {
        if (binding.hasErrors()) throw new OrgException(400, "날짜·식별자·버전의 입력 형식을 확인해 주세요.");
    }
}
