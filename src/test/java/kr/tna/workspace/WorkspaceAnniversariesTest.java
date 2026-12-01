package kr.tna.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.EmployeePersonnelMapper;
import kr.tna.org.OrgException;
import kr.tna.workspace.WorkspaceAnniversaries.Entry;
import org.junit.jupiter.api.Test;

class WorkspaceAnniversariesTest {
    private final BusinessCommands commands = mock(BusinessCommands.class);
    private final EmployeePersonnelMapper personnel = mock(EmployeePersonnelMapper.class);
    private final WorkspaceAnniversaryMapper mapper = mock(WorkspaceAnniversaryMapper.class);
    private final WorkspaceAnniversaries anniversaries = new WorkspaceAnniversaries(commands, personnel, mapper);
    private final TnaPrincipal admin = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            1, Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final TnaPrincipal staff = new TnaPrincipal(admin.tenantId(), admin.accountId(), admin.employeeId(),
            1, Set.of("EMPLOYEE", "APPROVER", "COMPANY_REPRESENTATIVE"), Instant.EPOCH);
    private final LocalDate today = LocalDate.of(2027, 2, 15);

    @Test void authorizedAdminGetsAllScopedBirthdaysWithTodayAndLeapDayFirst() {
        when(commands.readShared(eq(admin), eq("ATTENDANCE_ADMIN"), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(2).get());
        var priorBirthday = new Entry("합성 팀원 1", "01-02");
        var tomorrowBirthday = new Entry("합성 팀원 2", "02-16");
        var leapBirthday = new Entry("합성 팀원 3", "02-29");
        var laterBirthday = new Entry("합성 팀원 4", "12-15");
        var ownBirthday = new Entry("합성 직원", "02-15");
        when(mapper.organization(admin.tenantId(), admin.employeeId(), today))
                .thenReturn(List.of(priorBirthday, laterBirthday, leapBirthday, tomorrowBirthday, ownBirthday));

        assertEquals(List.of(ownBirthday, tomorrowBirthday, leapBirthday, laterBirthday, priorBirthday),
                anniversaries.forHome(admin, today));
        var scope = inOrder(commands, mapper);
        scope.verify(commands).readShared(eq(admin), eq("ATTENDANCE_ADMIN"), any());
        scope.verify(mapper).organization(admin.tenantId(), admin.employeeId(), today);
        scope.verifyNoMoreInteractions();
        verifyNoInteractions(personnel);
    }

    @Test void representativeAndApproverGetsOnlyTheirOwnBirthdayWithoutADateHorizon() {
        var birthday = new Entry("합성 직원", "06-21");
        self(staff, birthday);
        assertEquals(List.of(birthday), anniversaries.forHome(staff, today));
        var scope = inOrder(commands, personnel, mapper);
        scope.verify(commands).read(eq(staff), any());
        scope.verify(personnel).lock(staff.tenantId());
        scope.verify(mapper).self(staff.tenantId(), staff.employeeId(), today);
        scope.verifyNoMoreInteractions();
    }

    @Test void currentAdminDenialFallsBackToTheirOwnBirthdayWithoutReadingPeers() {
        when(commands.readShared(eq(admin), eq("ATTENDANCE_ADMIN"), any())).thenThrow(OrgException.forbidden());
        var own = new Entry("합성 담당자", "02-29");
        self(admin, own);
        assertEquals(List.of(own), anniversaries.forHome(admin, today));
        var scope = inOrder(commands, personnel, mapper);
        scope.verify(commands).readShared(eq(admin), eq("ATTENDANCE_ADMIN"), any());
        scope.verify(commands).read(eq(admin), any());
        scope.verify(personnel).lock(admin.tenantId());
        scope.verify(mapper).self(admin.tenantId(), admin.employeeId(), today);
        scope.verifyNoMoreInteractions();
    }

    @Test void unregisteredBirthdayIsOmitted() {
        self(staff, null);
        assertEquals(List.of(), anniversaries.forHome(staff, today));
    }

    @Test void deniedEmployeeReadNeverLoadsAnniversaryFields() {
        when(commands.read(eq(staff), any())).thenThrow(OrgException.forbidden());
        assertEquals(403, assertThrows(OrgException.class, () -> anniversaries.forHome(staff, today)).status());
        verifyNoInteractions(personnel, mapper);
    }

    private void self(TnaPrincipal actor, Entry birthday) {
        when(commands.read(eq(actor), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(mapper.self(actor.tenantId(), actor.employeeId(), today)).thenReturn(birthday);
    }
}
