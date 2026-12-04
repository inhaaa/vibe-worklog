package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PersonnelCategoryControllerTest {
    private final UUID tenant = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final TnaPrincipal admin = new TnaPrincipal(tenant, UUID.randomUUID(), UUID.randomUUID(),
            0, Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final EmployeeService employees = mock(EmployeeService.class);
    private final OrgCommands commands = mock(OrgCommands.class);
    private final PersonnelCategoryMapper categories = mock(PersonnelCategoryMapper.class);
    private final OrgAdminController controller = controller(new MockEnvironment());

    private OrgAdminController controller(MockEnvironment environment) {
        return new OrgAdminController(mock(OrganizationService.class), employees, mock(OrganizationHeadService.class),
                commands, mock(EmployeeAdminMapper.class), categories, environment);
    }

    @Test
    void readsOnlyTheChosenCategoryForEmployeesOnTheCurrentPage() {
        var employee = new OrgData.Employee(employeeId, "26001", "합성 사원", LocalDate.of(2026, 1, 1), null, true, 0);
        var record = UUID.randomUUID();
        when(employees.directory(admin, "합성", 1, null, "active", null))
                .thenReturn(new OrgData.EmployeeDirectory(List.of(employee), Map.of(), null, false));
        when(commands.readShared(eq(admin), any())).thenAnswer(invocation ->
                invocation.<Supplier<?>>getArgument(1).get());
        when(categories.entries(tenant, List.of(employeeId), "EDUCATION", false)).thenReturn(List.of(
                new PersonnelCategoryMapper.Entry(employeeId, record, "합성 학교", null,
                        LocalDate.of(2016, 3, 1), LocalDate.of(2020, 2, 1),
                        null, null, "BACHELOR", "정보학", "GRADUATED")));
        when(categories.versions(tenant, List.of(employeeId))).thenReturn(List.of(
                new PersonnelCategoryMapper.Version(employeeId, 7)));

        var model = controller.employeeBulkEdit(admin, "합성", 1, null, "active", null, "education").getModel();

        assertEquals("education", model.get("personnelCategory"));
        assertEquals(Map.of(employeeId, 7L), model.get("personnelCategoryVersions"));
        assertEquals(List.of(new OrgAdminController.CategoryRow(employeeId, record,
                List.of("합성 학교", "BACHELOR", "정보학", "GRADUATED", "2016-03-01", "2020-02-01", ""),
                Map.of("title", "합성 학교", "educationLevel", "BACHELOR", "major", "정보학",
                        "educationStatus", "GRADUATED", "effectiveFrom", "2016-03-01", "effectiveTo", "2020-02-01"))),
                model.get("personnelCategoryRows"));
        verify(commands).readShared(eq(admin), any());
        verify(categories).entries(tenant, List.of(employeeId), "EDUCATION", false);
        verify(categories).versions(tenant, List.of(employeeId));
        verifyNoMoreInteractions(categories);
    }

    @Test
    void basicBulkEditProjectsEmployeeVersionsWithoutChangingTheOldSheetContract() {
        var joinedOn = LocalDate.of(2026, 1, 1);
        var today = LocalDate.of(2026, 12, 2);
        var employee = new OrgData.Employee(employeeId, "26001", "합성 사원", joinedOn, null, true, 3);
        when(employees.directory(admin, "", 0, null, "all", null))
                .thenReturn(new OrgData.EmployeeDirectory(List.of(employee), Map.of(), null, false));
        when(commands.today()).thenReturn(today);
        when(commands.read(eq(admin), any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(commands.readShared(eq(admin), any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(categories.basics(tenant, List.of(employeeId))).thenReturn(List.of(
                new PersonnelCategoryMapper.Basic(employeeId, 3, 5, 7, employee.displayName(), joinedOn, null,
                        LocalDate.of(1990, 2, 1), "선임", "기획", "분석", "ON_LEAVE", LocalDate.of(2026, 11, 1),
                        "NEW", 12, null, "Synthetic Name", "UNKNOWN", null, "NO", "UNKNOWN", "UNKNOWN", null)));
        when(categories.personnelCodes(tenant)).thenReturn(List.of(
                new PersonnelCategoryMapper.ScopedCode("gradeName", "G01", "선임"),
                new PersonnelCategoryMapper.ScopedCode("gradeName", "G02", "선임"),
                new PersonnelCategoryMapper.ScopedCode("jobName", "J01", "분석")));

        var model = controller.employeeBulkEdit(admin, "", 0, null, "all", null, "basic").getModel();
        assertEquals(Map.of(employeeId, 7L), model.get("personnelCategoryVersions"));
        assertEquals(Map.of(employeeId, new OrgAdminController.BasicVersions(3, 5)), model.get("personnelBasicVersions"));
        assertEquals(Map.of("gradeName", List.of(new PersonnelCodeOptions.Option("G01", "선임")),
                "positionName", List.of(), "jobName", List.of(new PersonnelCodeOptions.Option("J01", "분석"))),
                model.get("personnelCodeOptions"));
        var records = assertInstanceOf(List.class, model.get("personnelCategoryRows"));
        var row = assertInstanceOf(OrgAdminController.CategoryRow.class, records.getFirst());
        assertEquals("합성 사원", row.fields().get("displayName"));
        assertEquals("Synthetic Name", row.fields().get("englishName"));
        assertEquals("2026-12-02", row.fields().get("effectiveFrom"));
        assertFalse(row.fields().containsKey("photoData"));
        assertFalse(row.fields().containsKey("photoAction"));

        var legacy = controller.employeeList(admin, "", 0, null, null, "all", null).getModel();
        assertFalse(legacy.containsKey("personnelCategoryRows"));
        assertFalse(legacy.containsKey("personnelBasicVersions"));
        assertFalse(legacy.containsKey("personnelCodeOptions"));
        verify(categories).basics(tenant, List.of(employeeId));
        verify(categories).personnelCodes(tenant);
        verifyNoMoreInteractions(categories);
    }

    @Test
    void onlyPrivateFamilySheetsProjectBirthDates() {
        var employee = new OrgData.Employee(employeeId, "26001", "합성 사원", LocalDate.of(2026, 1, 1), null, true, 0);
        var date = LocalDate.of(1993, 2, 12);
        when(employees.directory(admin, "", 0, null, "all", null))
                .thenReturn(new OrgData.EmployeeDirectory(List.of(employee), Map.of(), null, false));
        when(commands.readShared(eq(admin), any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(categories.entries(eq(tenant), eq(List.of(employeeId)), eq("FAMILY"), anyBoolean())).thenReturn(List.of(
                new PersonnelCategoryMapper.Entry(employeeId, UUID.randomUUID(), "부모", "1명", null, null,
                        "합성 가족", date, null, null, null)));
        var privateModel = controller.employeeBulkEdit(admin, "", 0, null, "all", null, "family").getModel();
        var privateRows = assertInstanceOf(List.class, privateModel.get("personnelCategoryRows"));
        var privateRow = assertInstanceOf(OrgAdminController.CategoryRow.class, privateRows.getFirst());
        assertEquals("1993-02-12", privateRow.fields().get("familyBirthDate"));
        assertEquals(List.of("부모", "합성 가족", "1993-02-12"), privateRow.cells());

        var demoEnvironment = new MockEnvironment();
        demoEnvironment.setActiveProfiles("public-demo");
        var demo = controller(demoEnvironment).employeeBulkEdit(admin, "", 0, null, "all", null, "family").getModel();
        var demoRows = assertInstanceOf(List.class, demo.get("personnelCategoryRows"));
        var demoRow = assertInstanceOf(OrgAdminController.CategoryRow.class, demoRows.getFirst());
        assertNull(demoRow.fields());
        assertEquals(List.of("부모", "합성 가족", ""), demoRow.cells());
        verify(categories).entries(tenant, List.of(employeeId), "FAMILY", true);
        verify(categories).entries(tenant, List.of(employeeId), "FAMILY", false);
    }

    @Test
    void validatesOnlyChangedCodeNamesAgainstTheCorrectFieldOptions() {
        var options = PersonnelCodeOptions.group(List.of(
                new PersonnelCategoryMapper.ScopedCode("gradeName", "G01", "선임"),
                new PersonnelCategoryMapper.ScopedCode("positionName", "P01", "팀장")));
        var before = new EmployeePersonnelData.Stored(null, "기존 직급", "기존 직책", null, null, null, 1);
        assertDoesNotThrow(() -> PersonnelCodeOptions.validate(options,
                Map.of("gradeName", "기존 직급", "positionName", "", "englishName", "합성 이름"), before));
        assertDoesNotThrow(() -> PersonnelCodeOptions.validate(options, Map.of("gradeName", "선임", "positionName", "팀장"), before));
        for (String rejected : List.of("G01", "팀장", "다른 직급")) {
            assertEquals(422, assertThrows(OrgException.class, () ->
                    PersonnelCodeOptions.validate(options, Map.of("gradeName", rejected), before)).status());
        }
        assertEquals(422, assertThrows(OrgException.class, () ->
                PersonnelCodeOptions.validate(options, Map.of("jobName", "분석"), before)).status());
    }

    @Test
    void rejectsUnknownCategoryBeforeReadingEmployeeData() {
        assertEquals(400, assertThrows(OrgException.class,
                () -> controller.employeeBulkEdit(admin, "", 0, null, "all", null, "unknown")).status());
        verifyNoInteractions(employees, categories);
    }
}
