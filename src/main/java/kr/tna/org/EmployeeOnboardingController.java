package kr.tna.org;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeOnboardingData.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Controller
public class EmployeeOnboardingController {
    static final String PATH = "/admin/employees/onboarding";
    private static final String HIRING = "/admin/employees/hiring";
    private static final String APPOINTMENTS = "/admin/employees/appointments";
    private static final String HIRING_COMMANDS = PATH + "/hiring";
    private static final String APPOINTMENT_COMMANDS = PATH + "/appointments";
    private static final Set<String> CREATE = Set.of("displayName", "joinedOn", "birthDate", "leftOn", "organizationId",
            "scheduleVersionId", "commandId", "reason", "_csrf");
    private static final Set<String> EDIT = Set.of("displayName", "joinedOn", "birthDate", "leftOn", "organizationId",
            "scheduleVersionId", "expectedVersion", "commandId", "reason", "_csrf");
    private static final Set<String> HIRING_CREATE = Set.of("displayName", "joinedOn", "birthDate", "leftOn",
            "englishName", "hireType", "groupJoinedOn", "recognizedCareerMonths", "commandId", "reason", "_csrf");
    private static final Set<String> HIRING_EDIT = Set.of("displayName", "joinedOn", "birthDate", "leftOn",
            "englishName", "hireType", "groupJoinedOn", "recognizedCareerMonths", "expectedVersion", "commandId", "reason", "_csrf");
    private static final Set<String> CONFIRM = Set.of("organizationId", "scheduleVersionId", "employeeNo",
            "expectedVersion", "expectedOrganizationVersion", "expectedTemplateVersion", "commandId", "reason", "_csrf");
    private static final Set<String> APPOINTMENT_CONFIRM = Set.of("organizationId", "scheduleVersionId", "gradeName", "positionName",
            "jobName", "expectedVersion", "expectedOrganizationVersion", "expectedTemplateVersion", "commandId", "reason", "_csrf");
    private static final Set<String> TRANSITION = Set.of("expectedVersion", "commandId", "reason", "_csrf");
    private static final Set<String> LIST_FILTERS = Set.of("q", "state", "from", "to", "page");
    private static final Set<String> BATCH_PARAMETERS = Set.of("action", "commandId", "rows", "_csrf");
    private static final JsonMapper BATCH_JSON = JsonMapper.builder().build();

    private final EmployeeOnboardingService onboarding;
    private final OrgCommands dates;

    public EmployeeOnboardingController(EmployeeOnboardingService onboarding, OrgCommands dates) {
        this.onboarding = onboarding;
        this.dates = dates;
    }

    @GetMapping({PATH, PATH + "/{id}", HIRING, HIRING + "/{id}", APPOINTMENTS, APPOINTMENTS + "/{id}"})
    ModelAndView view(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable(required = false) UUID id,
                      @RequestParam(defaultValue = "") String q, @RequestParam(required = false) State state,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                      @RequestParam(defaultValue = "0") int page, HttpServletRequest request) {
        Workspace workspace = workspace(request);
        if (request.getParameter("from") == null && request.getParameter("to") == null) {
            var month = YearMonth.from(dates.today());
            from = month.atDay(1);
            to = month.plusMonths(1).atEndOfMonth();
        }
        return page(onboarding.view(actor, q, state, from, to, page, id, null, null, false, workspace), workspace);
    }

    @PostMapping({PATH, HIRING_COMMANDS})
    ModelAndView create(@AuthenticationPrincipal TnaPrincipal actor, @ModelAttribute Form form,
                        BindingResult binding, HttpServletRequest request) {
        Workspace workspace = workspace(request);
        return submit(actor, null, form, Action.CREATE, binding, request,
                workspace == Workspace.HIRING ? HIRING_CREATE : CREATE, workspace);
    }

    @PostMapping({PATH + "/{id}/changes", HIRING_COMMANDS + "/{id}/changes"})
    ModelAndView edit(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                      BindingResult binding, HttpServletRequest request) {
        Workspace workspace = workspace(request);
        return submit(actor, id, form, Action.EDIT, binding, request,
                workspace == Workspace.HIRING ? HIRING_EDIT : EDIT, workspace);
    }

    @PostMapping(HIRING_COMMANDS + "/batch")
    ModelAndView hiringBatch(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam HiringBatchAction action,
                             @RequestParam UUID commandId, @RequestParam String rows, HttpServletRequest request) {
        if (request.getParameterMap().entrySet().stream().anyMatch(entry -> entry.getValue().length != 1
                || (!BATCH_PARAMETERS.contains(entry.getKey()) && !LIST_FILTERS.contains(entry.getKey())))) {
            throw new OrgException(400, "일괄 처리 입력 항목을 확인해 주세요.");
        }
        var list = ListContext.from(request);
        try {
            onboarding.hiringBatch(actor, commandId, action, parseHiringRows(rows));
            var redirect = new RedirectView(HIRING + list.queryString(), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException exception) {
            if (exception.status() != 409 && exception.status() != 422 && exception.status() != 503) throw exception;
            var result = page(onboarding.view(actor, list.q(), list.state(), list.from(), list.to(), list.page(),
                    null, null, null, exception.status() == 503, Workspace.HIRING), Workspace.HIRING);
            result.setStatus(HttpStatusCode.valueOf(exception.status()));
            return result.addObject("error", exception.getMessage());
        }
    }

    private static List<HiringBatchRow> parseHiringRows(String json) {
        if (json.length() > 10_000) throw OrgException.invalid("선택한 채용 건을 확인해 주세요.");
        try {
            return BATCH_JSON.readValue(json, new TypeReference<List<HiringBatchRow>>() { });
        } catch (JacksonException invalid) {
            throw OrgException.invalid("선택한 채용 건을 확인해 주세요.");
        }
    }

    @PostMapping({PATH + "/{id}/confirm", APPOINTMENT_COMMANDS + "/{id}/confirm"})
    ModelAndView confirm(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                         BindingResult binding, HttpServletRequest request) {
        Workspace workspace = workspace(request);
        return submit(actor, id, form, Action.CONFIRM, binding, request,
                workspace == Workspace.APPOINTMENTS ? APPOINTMENT_CONFIRM : CONFIRM, workspace);
    }

    @PostMapping({PATH + "/{id}/withdraw", HIRING_COMMANDS + "/{id}/withdraw"})
    ModelAndView withdraw(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                          BindingResult binding, HttpServletRequest request) {
        return submit(actor, id, form, Action.WITHDRAW, binding, request, TRANSITION, workspace(request));
    }

    @PostMapping(HIRING_COMMANDS + "/{id}/handoff")
    ModelAndView handoff(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                         BindingResult binding, HttpServletRequest request) {
        return submit(actor, id, form, Action.HANDOFF, binding, request, TRANSITION, Workspace.HIRING);
    }

    @PostMapping(APPOINTMENT_COMMANDS + "/{id}/return")
    ModelAndView returnToHiring(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                                BindingResult binding, HttpServletRequest request) {
        return submit(actor, id, form, Action.RETURN, binding, request, TRANSITION, Workspace.APPOINTMENTS);
    }

    @PostMapping(APPOINTMENT_COMMANDS + "/{id}/cancel")
    ModelAndView cancel(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id, @ModelAttribute Form form,
                        BindingResult binding, HttpServletRequest request) {
        return submit(actor, id, form, Action.CANCEL, binding, request, TRANSITION, Workspace.APPOINTMENTS);
    }

    private ModelAndView submit(TnaPrincipal actor, UUID id, Form form, Action action, BindingResult binding,
                                HttpServletRequest request, Set<String> allowed, Workspace workspace) {
        if (binding.hasErrors() || request.getParameterMap().entrySet().stream()
                .anyMatch(entry -> entry.getValue().length != 1 || (!allowed.contains(entry.getKey())
                        && (workspace == Workspace.ONBOARDING || !LIST_FILTERS.contains(entry.getKey()))))) {
            throw new OrgException(400, "입력 항목과 날짜·식별자 형식을 확인해 주세요.");
        }
        ListContext list = ListContext.from(request);
        try {
            UUID target = switch (action) {
                case CREATE, EDIT -> onboarding.save(actor, id, form, workspace == Workspace.HIRING);
                case CONFIRM -> onboarding.confirm(actor, id, form, workspace == Workspace.APPOINTMENTS);
                case HANDOFF, RETURN -> onboarding.setAppointmentPending(actor, id, form, action == Action.HANDOFF);
                case WITHDRAW -> onboarding.withdraw(actor, id, form, workspace != Workspace.ONBOARDING);
                case CANCEL -> onboarding.cancel(actor, id, form);
            };
            Workspace destination = switch (action) {
                case HANDOFF -> Workspace.APPOINTMENTS;
                case RETURN -> Workspace.HIRING;
                default -> workspace;
            };
            var redirect = new RedirectView(path(destination) + "/" + target
                    + (destination == workspace ? list.queryString() : ""), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException exception) {
            if (exception.status() != 409 && exception.status() != 422 && exception.status() != 503) throw exception;
            try {
                var view = page(onboarding.view(actor, list.q(), list.state(), list.from(), list.to(), list.page(), id, form, action,
                        exception.status() == 503, workspace), workspace);
                view.setStatus(HttpStatusCode.valueOf(exception.status()));
                return view.addObject("error", exception.getMessage());
            } catch (DataAccessException unavailable) {
                if (exception.status() == 503) throw exception;
                throw unavailable;
            }
        }
    }

    private record ListContext(String q, State state, LocalDate from, LocalDate to, int page, boolean allDates) {
        static ListContext from(HttpServletRequest request) {
            String query = request.getParameter("q");
            String state = request.getParameter("state");
            String page = request.getParameter("page");
            try {
                LocalDate from = date(request.getParameter("from"));
                LocalDate to = date(request.getParameter("to"));
                if (from != null && to != null && from.isAfter(to)) throw new IllegalArgumentException();
                int number = page == null || page.isBlank() ? 0 : Integer.parseInt(page);
                OrgCommands.offset(number);
                return new ListContext(query == null || query.isBlank() ? "" : OrgCommands.requiredText(query, 120, "이름 검색어"),
                        state == null || state.isBlank() ? null : State.valueOf(state), from, to, number,
                        from == null && to == null && (request.getParameter("from") != null || request.getParameter("to") != null));
            } catch (IllegalArgumentException | DateTimeException invalid) {
                throw new OrgException(400, "조회 날짜·상태·페이지를 확인해 주세요.");
            }
        }

        private static LocalDate date(String value) {
            if (value == null || value.isBlank()) return null;
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1 || date.getYear() > 9999) throw new IllegalArgumentException();
            return date;
        }

        String queryString() {
            var query = new StringJoiner("&", "?", "").setEmptyValue("");
            if (!q.isEmpty()) query.add("q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
            if (state != null) query.add("state=" + state.name());
            if (allDates) query.add("from=").add("to=");
            if (from != null) query.add("from=" + from);
            if (to != null) query.add("to=" + to);
            if (page > 0) query.add("page=" + page);
            return query.toString();
        }
    }

    private static Workspace workspace(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (atPath(path, HIRING) || atPath(path, HIRING_COMMANDS)) return Workspace.HIRING;
        if (atPath(path, APPOINTMENTS) || atPath(path, APPOINTMENT_COMMANDS)) return Workspace.APPOINTMENTS;
        return Workspace.ONBOARDING;
    }

    private static boolean atPath(String request, String path) {
        return request.equals(path) || request.startsWith(path + "/");
    }

    private static String path(Workspace workspace) {
        return switch (workspace) {
            case ONBOARDING -> PATH;
            case HIRING -> HIRING;
            case APPOINTMENTS -> APPOINTMENTS;
        };
    }

    private static ModelAndView page(View view, Workspace workspace) {
        String name = switch (workspace) {
            case ONBOARDING -> "org/onboarding";
            case HIRING -> "org/hiring";
            case APPOINTMENTS -> "org/appointments";
        };
        return new ModelAndView(name).addObject("onboarding", view);
    }
}
