package kr.tna.org;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.servlet.view.RedirectView;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class OrgAdminPersonnelHomeTest {
    private final EmployeeService employees = mock(EmployeeService.class);
    private final OrgAdminController controller = new OrgAdminController(mock(OrganizationService.class), employees,
            mock(OrganizationHeadService.class), mock(OrgCommands.class), mock(EmployeeAdminMapper.class),
            mock(PersonnelCategoryMapper.class), new MockEnvironment());

    @Test
    void opensTheSignedInEmployeesPersonnelByDefault() {
        var employeeId = UUID.randomUUID();
        var view = controller.employees(actor(employeeId), null, null, null, null, null);
        assertEquals("/admin/employees/" + employeeId + "/personnel", assertInstanceOf(RedirectView.class, view.getView()).getUrl());
        verifyNoInteractions(employees);
    }

    @Test
    void honorsTheExplicitEmployeeSelector() {
        var admin = actor(UUID.randomUUID());
        var selected = UUID.randomUUID();
        var view = controller.employees(admin, null, null, null, null, selected);
        assertEquals("/admin/employees/" + selected + "/personnel", assertInstanceOf(RedirectView.class, view.getView()).getUrl());
        verify(employees).get(admin, selected);
    }

    @Test
    void keepsThePersonnelLookupAvailableForAnAccountWithoutAnEmployee() {
        var view = controller.employees(actor(null), null, null, null, null, null);
        assertEquals("org/personnel-home", view.getViewName());
        verifyNoInteractions(employees);
    }

    private TnaPrincipal actor(UUID employeeId) {
        return new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), employeeId, 0,
                Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    }
}
