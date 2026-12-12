package kr.tna.request;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeService;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgData.Employee;
import kr.tna.org.OrgException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EmploymentLeaveControllerTest {
    @Test
    void readsFirstVisibleEmployeeUnlessSelectedAndSkipsEmptyResultsAndSelf() {
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), Instant.EPOCH);
        var commands = mock(OrgCommands.class);
        when(commands.readShared(eq(actor), any())).thenAnswer(call -> call.getArgument(1, Supplier.class).get());
        var people = mock(EmployeeService.class);
        var monthly = mock(EmploymentAccrualService.class);
        var exits = mock(LeaveExitService.class);
        var controller = new EmploymentLeaveController(people, monthly, exits, commands, mock(LocalDemoLogin.class));
        var first = mock(Employee.class);
        var firstId = UUID.randomUUID();
        when(first.id()).thenReturn(firstId);
        when(people.listOtherEmployees(actor, "", 0)).thenReturn(List.of(first));
        var request = new MockHttpServletRequest();

        controller.directory(actor, "", 0, null, request);
        verify(monthly).preview(actor, firstId);
        verify(exits).preview(actor, firstId);
        var explicit = UUID.randomUUID();
        controller.directory(actor, "", 0, explicit, request);
        verify(monthly).preview(actor, explicit);
        verify(exits).preview(actor, explicit);
        controller.directory(actor, "없음", 0, null, request);
        assertEquals(403, assertThrows(OrgException.class,
                () -> controller.directory(actor, "", 0, actor.employeeId(), request)).status());
        verifyNoMoreInteractions(monthly, exits);
    }
}
