package kr.tna.codes;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.BulkData;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppointmentCodeManagementTest {
    @Test void publicDemoCannotChangeAppointmentCodesThroughCommonCodeManagement() {
        var actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 0,
                Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
        var groupId = UUID.randomUUID();
        var mapper = mock(CodeMapper.class);
        var commands = mock(OrgCommands.class);
        var environment = new MockEnvironment();
        environment.setActiveProfiles("public-demo");
        var service = new CodeManagementService(mapper, commands, environment);
        var row = new CodeData.CodeRow(UUID.randomUUID().toString(), null, null, BulkData.Operation.CREATE, groupId,
                "PROMOTION", "승진", "", 3, true);
        var form = new BulkData.Form<>(UUID.randomUUID(), "합성 코드 추가", List.of(row));
        when(mapper.group(actor.tenantId(), groupId)).thenReturn(
                new CodeData.Group(groupId, "APPOINTMENT_TYPE", "발령구분", "", 0, true, true, 0));
        when(commands.executeBatch(eq(actor), eq(form.commandId()), anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    invocation.<Supplier<List<BulkData.Change>>>getArgument(6).get();
                    return null;
                });

        assertEquals(403, assertThrows(OrgException.class, () -> service.saveCodes(actor, groupId, form)).status());
        verify(mapper, never()).insertCode(any(), any(), any());
    }
}
