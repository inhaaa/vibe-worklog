package kr.tna.request;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgCommands;
import kr.tna.workspace.ProfileCompanyMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LeaveOperationsDatesTest {
    @Test
    void seoulMonthStartsAtMidnightAndFiltersTheFirstQuery() {
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), Instant.EPOCH);
        var commands = mock(OrgCommands.class);
        when(commands.read(eq(actor), any())).thenAnswer(call -> call.getArgument(1, Supplier.class).get());
        var mapper = mock(LeaveOperationsMapper.class);
        when(mapper.counts(any(), any(), any())).thenReturn(new LeaveOperationsData.Counts(0, 0, 0, 0));
        var clock = Clock.fixed(Instant.parse("2028-01-31T15:00:00Z"), ZoneOffset.UTC);
        var queries = new LeaveOperationsQueries(commands, mock(LeaveWorkflowMapper.class),
                mock(ProfileCompanyMapper.class), mapper, clock);

        var entry = queries.read(actor, "PENDING", "", "", null, null, null, "", 0);
        assertEquals("2028-02-01", entry.from());
        assertEquals("2028-02-29", entry.to());
        var first = LocalDate.of(2028, 2, 1);
        var search = new LeaveOperationsData.Search("PENDING", "", "", first, first.plusDays(28), null, "", 0);
        verify(mapper).counts(actor.tenantId(), first, search);
        verify(mapper).rows(actor.tenantId(), first, search);

        var cleared = queries.read(actor, "ALL", "", "", "", "", null, "Kim", 1);
        assertEquals("", cleared.from());
        assertEquals("", cleared.to());
        verify(mapper).rows(actor.tenantId(), first,
                new LeaveOperationsData.Search("ALL", "", "", null, null, null, "Kim", 50));
        var invalid = queries.read(actor, "ALL", "", "", "2027-11-09", null, null, "", 0);
        assertNotNull(invalid.error());
        assertEquals("2027-11-09", invalid.from());
        assertEquals("", invalid.to());
    }
}
