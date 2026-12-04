package kr.tna.org;

import java.util.UUID;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class OrgAdminController {
    static final String EMPLOYEE_BULK_EDIT_PATH = "/admin/employees/bulk-edit";

    private final OrganizationService organizations;
    private final EmployeeService employees;
    private final OrganizationHeadService heads;
    private final OrgCommands commands;
    private final EmployeeAdminMapper employeeMapper;
    private final PersonnelCategoryMapper categories;
    private final boolean publicDemo;

    public OrgAdminController(OrganizationService organizations, EmployeeService employees, OrganizationHeadService heads,
            OrgCommands commands, EmployeeAdminMapper employeeMapper, PersonnelCategoryMapper categories, Environment environment) {
        this.organizations = organizations;
        this.employees = employees;
        this.heads = heads;
        this.commands = commands;
        this.employeeMapper = employeeMapper;
        this.categories = categories;
        this.publicDemo = environment.acceptsProfiles(Profiles.of("public-demo"));
    }

    @GetMapping("/admin/organizations")
    ModelAndView organizations(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestParam(required = false) UUID organizationId, @RequestParam(required = false) UUID createdCommand,
            @RequestParam(defaultValue = "false") boolean headSaved) {
        var view = organizationWorkspace(actor, organizationId).addObject("headSaved", headSaved);
        if (createdCommand != null) view.addObject("createdOrganizations", organizations.creationResults(actor, createdCommand));
        return view;
    }

    @GetMapping("/admin/organizations/{id}/panel")
    ModelAndView organizationPanel(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id) {
        return new ModelAndView("org/organization-panel").addObject("organizationPanel", heads.panel(actor, id));
    }

    @GetMapping("/admin/approval-units")
    ModelAndView approvalUnitsPage(@AuthenticationPrincipal TnaPrincipal actor) {
        return approvalUnits(actor);
    }

    @PostMapping("/admin/organizations")
    ModelAndView createOrganization(@AuthenticationPrincipal TnaPrincipal actor,
            @ModelAttribute("form") OrgData.OrganizationForm form, BindingResult binding) {
        checkBinding(binding);
        return submit(() -> organizations.create(actor, form), "/admin/organizations/",
                error -> organizationWorkspace(actor, form.parentId()));
    }

    @GetMapping("/admin/organizations/{id}")
    ModelAndView organization(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id) {
        return organizationDetail(actor, id, null);
    }

    @PostMapping("/admin/organizations/{id}/changes")
    ModelAndView changeOrganization(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id,
            @ModelAttribute("form") OrgData.OrganizationForm form, BindingResult binding) {
        checkBinding(binding);
        return submit(() -> organizations.update(actor, id, form), "/admin/organizations/",
                error -> organizationDetail(actor, id, form));
    }

    @GetMapping("/admin/employees")
    ModelAndView employees(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestParam(required = false) String q, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) UUID organizationId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID employeeId) {
        if (q != null || page != null || organizationId != null || status != null) {
            return employeeList(actor, q == null ? "" : q, page == null ? 0 : page, null,
                    organizationId, status == null ? "all" : status, employeeId);
        }
        if (employeeId != null) employees.get(actor, employeeId);
        UUID selectedId = employeeId != null ? employeeId : actor.employeeId();
        if (selectedId != null) {
            return new ModelAndView(new RedirectView("/admin/employees/" + selectedId + "/personnel", true));
        }
        return new ModelAndView("org/personnel-home");
    }

    @GetMapping(EMPLOYEE_BULK_EDIT_PATH)
    ModelAndView employeeBulkEdit(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) UUID organizationId,
            @RequestParam(defaultValue = "all") String status,
            @RequestParam(required = false) UUID employeeId,
            @RequestParam(defaultValue = "basic") String category) {
        PersonnelTab selected = PersonnelTab.parse(category);
        if (selected == PersonnelTab.BASIC && !publicDemo) {
            return commands.readShared(actor, () ->
                    employeeList(actor, q, page, null, organizationId, status, employeeId, selected, true));
        }
        return employeeList(actor, q, page, null, organizationId, status, employeeId, selected, false);
    }

    @PostMapping("/admin/employees")
    ModelAndView createEmployee(@AuthenticationPrincipal TnaPrincipal actor,
            @ModelAttribute("form") OrgData.EmployeeForm form, BindingResult binding) {
        checkBinding(binding);
        return submit(() -> employees.create(actor, form), "/admin/employees/",
                error -> employeeList(actor, "", 0, form));
    }

    @GetMapping("/admin/employees/{id}")
    ModelAndView employee(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id) {
        return employeeDetail(actor, id, null, null);
    }

    @PostMapping("/admin/employees/{id}/changes")
    ModelAndView changeEmployee(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id,
            @ModelAttribute("form") OrgData.EmployeeForm form, BindingResult binding) {
        checkBinding(binding);
        return submit(() -> employees.update(actor, id, form), "/admin/employees/",
                error -> employeeDetail(actor, id, form, null));
    }

    @PostMapping("/admin/employees/{id}/assignments")
    ModelAndView assign(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id,
            @ModelAttribute("assignmentForm") OrgData.AssignmentForm form, BindingResult binding) {
        checkBinding(binding);
        return submit(() -> employees.assign(actor, id, form), "/admin/employees/",
                error -> employeeDetail(actor, id, null, form));
    }

    /** The whole organization tree in one sheet; the selected organization's detail travels with the page. */
    ModelAndView organizationWorkspace(TnaPrincipal actor, UUID requested) {
        // ponytail: every organization in one payload; page the tree server-side if a tenant outgrows a few thousand units.
        var all = organizations.options(actor);
        UUID selected = requested != null && all.stream().anyMatch(row -> row.id().equals(requested)) ? requested : firstRoot(all);
        var view = new ModelAndView("org/organizations")
                .addObject("organizationSheet", BulkData.organizations(UUID.randomUUID(), "", all, List.of(), List.of()))
                .addObject("organizationHeadsById", heads.organizationSheetHeads(actor))
                .addObject("selectedOrganizationId", selected);
        if (selected != null) view.addObject("organizationPanel", heads.panel(actor, selected));
        return view;
    }

    ModelAndView approvalUnits(TnaPrincipal actor) {
        return new ModelAndView("org/approval-units").addObject("organizationSheet",
                BulkData.organizations(UUID.randomUUID(), "", organizations.options(actor), List.of(), List.of()));
    }

    @SuppressWarnings("unchecked")
    static List<OrgData.Organization> workspaceOrganizations(ModelAndView page) {
        return (List<OrgData.Organization>) ((BulkData.Sheet) page.getModel().get("organizationSheet")).latestRows();
    }

    private static UUID firstRoot(List<OrgData.Organization> all) {
        var ids = all.stream().map(OrgData.Organization::id).collect(Collectors.toSet());
        return all.stream().filter(row -> row.active() && (row.parentId() == null || !ids.contains(row.parentId())))
                .min(java.util.Comparator.comparingInt(OrgData.Organization::sortOrder).thenComparing(OrgData.Organization::code))
                .map(OrgData.Organization::id).orElse(null);
    }

    private ModelAndView organizationDetail(TnaPrincipal actor, UUID id, OrgData.OrganizationForm form) {
        var org = organizations.get(actor, id);
        return options(new ModelAndView("org/organization").addObject("organization", org)
                .addObject("form", form != null ? form : new OrgData.OrganizationForm(
                        org.code(), org.name(), org.parentId(), org.active(), org.version(), "", UUID.randomUUID(), org.approvalUnit())), actor);
    }

    private ModelAndView employeeList(TnaPrincipal actor, String q, int page, OrgData.EmployeeForm form) {
        return employeeList(actor, q, page, form, null, "all", null);
    }

    ModelAndView employeeList(TnaPrincipal actor, String q, int page, OrgData.EmployeeForm form,
            UUID organizationId, String status, UUID employeeId) {
        return employeeList(actor, q, page, form, organizationId, status, employeeId, PersonnelTab.BASIC, false);
    }

    private ModelAndView employeeList(TnaPrincipal actor, String q, int page, OrgData.EmployeeForm form,
            UUID organizationId, String status, UUID employeeId, PersonnelTab category, boolean editBasic) {
        var directory = employees.directory(actor, q, page, organizationId, status, employeeId);
        var list = directory.employees();
        var view = new ModelAndView("org/employees").addObject("employees", list)
                .addObject("employeeSheet", BulkData.employees(UUID.randomUUID(), "", list, List.of(), List.of()))
                .addObject("employeeOrganizations", directory.organizationNames())
                .addObject("selectedEmployee", directory.selectedEmployee())
                .addObject("pageEmployeeCount", list.size())
                .addObject("pageActiveCount", (int) list.stream().filter(OrgData.Employee::active).count())
                .addObject("pageInactiveCount", (int) list.stream().filter(employee -> !employee.active()).count())
                .addObject("organizationId", organizationId).addObject("status", status)
                .addObject("hasNext", directory.hasNext()).addObject("q", q).addObject("page", page)
                .addObject("form", form != null ? form : new OrgData.EmployeeForm(
                        "", "", null, null, true, null, "", UUID.randomUUID()));
        view.addObject("personnelCategory", category.id());
        if (category == PersonnelTab.BASIC) {
            if (editBasic) addBasicCategory(view, actor.tenantId(), list);
            return options(employeeContext(view, actor, list), actor);
        }
        var ids = list.stream().map(OrgData.Employee::id).toList();
        var snapshot = ids.isEmpty() ? new CategorySnapshot(List.of(), Map.of())
                : commands.readShared(actor, () -> categorySnapshot(actor.tenantId(), category, ids));
        return options(view.addObject("personnelCategoryRows", snapshot.rows())
                .addObject("personnelCategoryVersions", snapshot.versions()).addObject("personnelAsOf", commands.today())
                .addObject("publicDemo", publicDemo), actor);
    }

    public record CategoryRow(UUID employeeId, UUID recordId, List<String> cells, Map<String, String> fields) { }

    record BasicVersions(long employeeVersion, long personnelVersion) { }

    private void addBasicCategory(ModelAndView view, UUID tenant, List<OrgData.Employee> employees) {
        var ids = employees.stream().map(OrgData.Employee::id).toList();
        var values = ids.isEmpty() ? List.<PersonnelCategoryMapper.Basic>of() : categories.basics(tenant, ids);
        var detailsVersions = new LinkedHashMap<UUID, Long>();
        var basicVersions = new LinkedHashMap<UUID, BasicVersions>();
        var today = commands.today();
        var records = values.stream().map(row -> {
            detailsVersions.put(row.employeeId(), row.detailsVersion());
            basicVersions.put(row.employeeId(), new BasicVersions(row.employeeVersion(), row.personnelVersion()));
            var effectiveFrom = row.effectiveFrom() != null && row.effectiveFrom().isAfter(today) ? row.effectiveFrom() : today;
            return new CategoryRow(row.employeeId(), null, List.of(), categoryFields(
                    "displayName", row.displayName(), "joinedOn", row.joinedOn(), "leftOn", row.leftOn(),
                    "birthDate", row.birthDate(), "gradeName", row.gradeName(), "positionName", row.positionName(),
                    "jobName", row.jobName(), "employmentStatus", row.employmentStatus(), "effectiveFrom", effectiveFrom,
                    "admissionType", row.admissionType(), "recognizedMonths", row.recognizedMonths(),
                    "groupJoinedOn", row.groupJoinedOn(), "englishName", row.englishName(),
                    "maritalStatus", row.maritalStatus(), "marriedOn", row.marriedOn(), "veteranStatus", row.veteranStatus(),
                    "disabilityStatus", row.disabilityStatus(), "militaryStatus", row.militaryStatus(),
                    "militaryBranch", row.militaryBranch()));
        }).toList();
        view.addObject("personnelCategoryRows", records).addObject("personnelCategoryVersions", detailsVersions)
                .addObject("personnelBasicVersions", basicVersions)
                .addObject("personnelCodeOptions", PersonnelCodeOptions.group(categories.personnelCodes(tenant)));
    }

    private record CategorySnapshot(List<CategoryRow> rows, Map<UUID, Long> versions) { }

    private CategorySnapshot categorySnapshot(UUID tenant, PersonnelTab category, List<UUID> ids) {
        var rows = categoryRows(tenant, category, ids);
        var versions = new LinkedHashMap<UUID, Long>();
        if (!publicDemo && PersonnelCategoryBatch.editable(category)) {
            ids.forEach(id -> versions.put(id, 0L));
            categories.versions(tenant, ids).forEach(row -> versions.put(row.employeeId(), row.version()));
        }
        return new CategorySnapshot(rows, versions);
    }

    private List<CategoryRow> categoryRows(UUID tenant, PersonnelTab category, List<UUID> ids) {
        return switch (category) {
            case APPOINTMENTS -> categories.appointments(tenant, ids).stream().map(row ->
                    categoryRow(row.employeeId(), row.id(), null, row.organizationName(), row.initial() ? "입사" : "소속 배정",
                            row.from(), row.to())).toList();
            case CONTACT -> categories.contacts(tenant, ids).stream().map(row ->
                    categoryRow(row.employeeId(), null, categoryFields("postalCode", row.postalCode(), "address", row.address(),
                                    "mobilePhone", row.mobilePhone(), "contactEmail", row.contactEmail()),
                            row.address(), row.mobilePhone(), row.contactEmail())).toList();
            case FAMILY, EDUCATION, QUALIFICATION, LANGUAGE -> categories.entries(tenant, ids, category.name(),
                            category == PersonnelTab.FAMILY && !publicDemo)
                    .stream().map(row -> switch (category) {
                        case FAMILY -> familyCategoryRow(row);
                        case EDUCATION -> categoryRow(row.employeeId(), row.id(),
                                categoryFields("title", row.title(), "educationLevel", row.educationLevel(), "major", row.major(),
                                        "educationStatus", row.educationStatus(), "effectiveFrom", row.from(), "effectiveTo", row.to()),
                                row.title(), row.educationLevel(),
                                row.major(), row.educationStatus(), row.from(), row.to(), structuredDetail(row.detail()));
                        default -> categoryRow(row.employeeId(), row.id(),
                                categoryFields("title", row.title(), "detail", structuredDetail(row.detail()),
                                        "effectiveFrom", row.from(), "effectiveTo", row.to()), row.title(), structuredDetail(row.detail()),
                                row.from(), row.to());
                    }).toList();
            case BASIC -> List.of();
        };
    }

    private CategoryRow familyCategoryRow(PersonnelCategoryMapper.Entry row) {
        var familyBirthDate = publicDemo ? null : row.familyBirthDate();
        return categoryRow(row.employeeId(), row.id(),
                categoryFields("relationship", relationship(row.title()), "familyName", row.familyName(),
                        "familyBirthDate", familyBirthDate, "effectiveFrom", row.from(), "effectiveTo", row.to()),
                row.title(), row.familyName(), familyBirthDate);
    }

    private static CategoryRow categoryRow(UUID employeeId, UUID recordId, Map<String, String> fields, Object... values) {
        return new CategoryRow(employeeId, recordId, java.util.Arrays.stream(values)
                .map(value -> Objects.toString(value, "")).toList(), fields);
    }

    private Map<String, String> categoryFields(Object... values) {
        if (publicDemo) return null;
        var fields = new LinkedHashMap<String, String>();
        for (int index = 0; index < values.length; index += 2) {
            fields.put((String) values[index], Objects.toString(values[index + 1], null));
        }
        return fields;
    }

    private static String relationship(String title) {
        return switch (title) {
            case "배우자" -> "SPOUSE";
            case "자녀" -> "CHILD";
            case "부모" -> "PARENT";
            case "기타" -> "OTHER";
            default -> null;
        };
    }

    private static String structuredDetail(String detail) {
        var prefix = "[worklog:personnel-v1] ";
        return detail != null && detail.startsWith(prefix) ? detail.substring(prefix.length()) : detail;
    }

    ModelAndView employeeContext(ModelAndView view, TnaPrincipal actor, List<OrgData.Employee> employees) {
        var contexts = new LinkedHashMap<UUID, OrganizationHeadData.EmployeeContext>();
        var basics = new LinkedHashMap<UUID, EmployeeAdminMapper.PersonnelBasic>();
        var asOf = commands.today();
        for (int offset = 0; offset < employees.size(); offset += 50) {
            var ids = employees.subList(offset, Math.min(offset + 50, employees.size())).stream().map(OrgData.Employee::id).toList();
            contexts.putAll(heads.employeeSheetContext(actor, ids));
            commands.read(actor, () -> employeeMapper.personnelBasics(actor.tenantId(), ids, asOf))
                    .forEach(detail -> basics.put(detail.employeeId(), detail));
        }
        return view.addObject("employeeContext", contexts).addObject("personnelBasics", basics)
                .addObject("personnelAsOf", asOf).addObject("publicDemo", publicDemo);
    }

    private ModelAndView employeeDetail(TnaPrincipal actor, UUID id,
            OrgData.EmployeeForm form, OrgData.AssignmentForm assignmentForm) {
        var employee = employees.get(actor, id);
        return options(new ModelAndView("org/employee").addObject("employee", employee)
                .addObject("assignments", employees.assignments(actor, id))
                .addObject("form", form != null ? form : new OrgData.EmployeeForm(
                        employee.employeeNo(), employee.displayName(), employee.joinedOn(), employee.leftOn(),
                        employee.active(), employee.version(), "", UUID.randomUUID()))
                .addObject("assignmentForm", assignmentForm != null ? assignmentForm : new OrgData.AssignmentForm(
                        null, null, employee.version(), "", UUID.randomUUID())), actor);
    }

    private ModelAndView options(ModelAndView view, TnaPrincipal actor) {
        var options = organizations.options(actor);
        return view.addObject("options", options).addObject("orgNames", options.stream().collect(
                Collectors.toMap(OrgData.Organization::id, OrgData.Organization::name)));
    }

    private ModelAndView submit(Supplier<UUID> action, String path, Function<OrgException, ModelAndView> invalid) {
        try {
            RedirectView redirect = new RedirectView(path + action.get(), true);
            redirect.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(redirect);
        } catch (OrgException exception) {
            if (exception.status() != 409 && exception.status() != 422) throw exception;
            ModelAndView view = invalid.apply(exception);
            view.addObject("error", exception.getMessage());
            view.setStatus(HttpStatusCode.valueOf(exception.status()));
            return view;
        }
    }

    private void checkBinding(BindingResult binding) {
        if (binding.hasErrors()) throw new OrgException(400, "날짜·식별자·버전의 입력 형식을 확인해 주세요.");
    }
}
