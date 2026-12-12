package kr.tna.payroll;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.worktime.MonthCloseExportMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PayrollHandoffDatesTest {
    @Test
    void previousMonthForBothMenusAndAllMonthsWhenInboxIsCleared() {
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                Set.of("EMPLOYEE", "ATTENDANCE_ADMIN", "PAYROLL_REVIEWER"), Instant.EPOCH);
        var commands = mock(BusinessCommands.class);
        when(commands.readShared(eq(actor), anyString(), any())).thenAnswer(call -> call.getArgument(2, Supplier.class).get());
        var dates = mock(OrgCommands.class);
        when(dates.today()).thenReturn(LocalDate.of(2027, 1, 1));
        var mapper = mock(PayrollHandoffMapper.class);
        var service = new PayrollHandoffService(commands, dates, mock(LocalDemoLogin.class),
                mapper, mock(MonthCloseExportMapper.class), JsonMapper.builder().build());

        assertEquals("2026-12", service.preview(actor, null).month());
        assertEquals("2026-12", service.inbox(actor, null, null, 0).month());
        verify(mapper).list(actor.tenantId(), LocalDate.of(2026, 12, 1), null, 51, 0);
        assertNull(service.inbox(actor, "", null, 1).month());
        verify(mapper).list(actor.tenantId(), null, null, 51, 50);
        assertEquals("2026-09", service.preview(actor, "2026-09").month());
        assertThrows(OrgException.class, () -> service.preview(actor, ""));
    }
}
