package kr.tna.org;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeeOnboardingData.Form;
import kr.tna.schedule.ScheduleMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppointmentNotesTest {
    private static final LocalDate JOINED = LocalDate.of(2026, 12, 3);
    private final UUID commandId = UUID.randomUUID();
    private final UUID draft = UUID.randomUUID();
    private final TnaPrincipal admin = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            0, Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final OrgCommands commands = mock(OrgCommands.class);
    private final MockEnvironment environment = new MockEnvironment();
    private final EmployeeOnboardingService hiring = new EmployeeOnboardingService(commands,
            mock(EmployeeOnboardingMapper.class), mock(EmployeeAdminMapper.class), mock(OrganizationAdminMapper.class),
            mock(ScheduleMapper.class), mock(EmployeePersonnelMapper.class), mock(AccountProvisioning.class),
            mock(AccountAdminMapper.class), Clock.systemUTC(), environment, mock(AppointmentTypes.class),
            mock(PersonnelCategoryMapper.class), mock(EmployeePersonalDetailsMapper.class));
    private final EmployeeAppointmentService appointments = new EmployeeAppointmentService(commands,
            mock(AppointmentTypes.class), mock(AppointmentMapper.class), mock(EmployeeService.class),
            mock(EmployeeAdminMapper.class), mock(EmployeeOnboardingMapper.class), mock(EmployeePersonnelMapper.class),
            mock(PersonnelCategoryMapper.class), environment);

    @Test void hiringSaveUsesTheSameCommandForMissingAndBlankNotes() {
        hiring.save(admin, null, form(null), true);
        hiring.save(admin, null, form("  "), true);

        var hash = ArgumentCaptor.forClass(String.class);
        var reason = ArgumentCaptor.forClass(String.class);
        verify(commands, times(2)).execute(eq(admin), eq(commandId), eq("ONBOARDING_CREATE"),
                eq("EMPLOYEE_ONBOARDING"), hash.capture(), reason.capture(), any());
        assertThat(hash.getAllValues()).hasSize(2).containsOnly(hash.getValue());
        assertThat(reason.getAllValues()).containsExactly("채용자 등록", "채용자 등록");
    }

    @Test void hiringHandoffAndReturnPermitEmptyNotesAndFallbacksDiffer() {
        hiring.setAppointmentPending(admin, draft, form("  "), true);
        hiring.setAppointmentPending(admin, draft, form(null), false);

        verify(commands).execute(eq(admin), eq(commandId), eq("ONBOARDING_HANDOFF"), eq("EMPLOYEE_ONBOARDING"),
                anyString(), eq("최초 발령 요청"), any());
        verify(commands).execute(eq(admin), eq(commandId), eq("ONBOARDING_RETURN"), eq("EMPLOYEE_ONBOARDING"),
                anyString(), eq("채용으로 반환"), any());
    }

    @Test void firstAppointmentPermitsAnEmptyNoteButLegacyCommandsKeepTheirReasonRequirement() {
        hiring.confirm(admin, draft, form(null), true);

        verify(commands).execute(eq(admin), eq(commandId), eq("ONBOARDING_CONFIRM"), eq("EMPLOYEE_ONBOARDING"),
                anyString(), eq("최초 발령 확정"), any());
        assertThatThrownBy(() -> hiring.confirm(admin, draft, form(null), false)).isInstanceOf(OrgException.class);
        assertThatThrownBy(() -> hiring.save(admin, null, form(" "), false)).isInstanceOf(OrgException.class);
    }

    @Test void existingEmployeeAppointmentSeparatesMissingNoteFromAnIdenticalAuthoredNote() {
        var organization = UUID.randomUUID();
        appointments.confirm(admin, transfer(organization, null));
        appointments.confirm(admin, transfer(organization, "  재직자 발령 확정  "));

        var hash = ArgumentCaptor.forClass(String.class);
        var reason = ArgumentCaptor.forClass(String.class);
        verify(commands, times(2)).execute(eq(admin), eq(commandId), eq("EMPLOYEE_APPOINTMENT_CONFIRM"),
                eq("EMPLOYEE"), hash.capture(), reason.capture(), any());
        assertThat(hash.getAllValues()).doesNotHaveDuplicates();
        assertThat(reason.getAllValues()).containsExactly("재직자 발령 확정", "재직자 발령 확정");
    }

    @Test void onlyHiringWithdrawalPermitsAnEmptyNote() {
        hiring.withdraw(admin, draft, form(" "), true);

        verify(commands).execute(eq(admin), eq(commandId), eq("ONBOARDING_WITHDRAW"), eq("EMPLOYEE_ONBOARDING"),
                anyString(), eq("채용 철회"), any());
        assertThatThrownBy(() -> hiring.withdraw(admin, draft, form(null), false)).isInstanceOf(OrgException.class);
    }

    private Form form(String note) {
        return new Form("합성 사원", JOINED, null, null, null, null, 0L, null, null, commandId, note,
                JOINED.minusYears(30), null, null, null, null, null, null, null);
    }

    private EmployeeAppointmentService.Input transfer(UUID organization, String note) {
        return new EmployeeAppointmentService.Input(AppointmentTypes.Type.TRANSFER, admin.employeeId(), 0L, 0L,
                JOINED, organization, null, null, null, commandId, note);
    }
}
