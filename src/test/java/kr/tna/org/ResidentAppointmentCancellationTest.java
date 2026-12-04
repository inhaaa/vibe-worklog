package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.EmployeePersonnelData.Stored;
import kr.tna.org.OrgData.Assignment;
import kr.tna.org.OrgData.Employee;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResidentAppointmentCancellationTest {
    private final UUID tenant = UUID.randomUUID(), employeeId = UUID.randomUUID(), actorId = UUID.randomUUID();
    private final UUID appointment = UUID.randomUUID(), predecessor = UUID.randomUUID(), added = UUID.randomUUID();
    private final UUID oldOrg = UUID.randomUUID(), newOrg = UUID.randomUUID(), command = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 12, 3), start = day.minusMonths(3);
    private final TnaPrincipal admin = new TnaPrincipal(tenant, actorId, UUID.randomUUID(), 0,
            Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final OrgCommands commands = mock(OrgCommands.class);
    private final AppointmentMapper audits = mock(AppointmentMapper.class);
    private final EmployeeService employees = mock(EmployeeService.class);
    private final EmployeeAdminMapper assignments = mock(EmployeeAdminMapper.class);
    private final EmployeePersonnelMapper personnel = mock(EmployeePersonnelMapper.class);
    private final MockEnvironment environment = new MockEnvironment();
    private final EmployeeAppointmentService service = service();

    @BeforeEach
    void setup() {
        when(commands.today()).thenReturn(day);
        when(commands.execute(eq(admin), eq(command), eq("EMPLOYEE_APPOINTMENT_CANCEL"), eq("EMPLOYEE_APPOINTMENT"),
                anyString(), anyString(), any())).thenAnswer(call -> call.<Supplier<OrgCommands.Change>>getArgument(6).get().targetId());
        when(audits.latestConfirmation(tenant, employeeId)).thenReturn(appointment);
        when(audits.lockEmployee(tenant, employeeId)).thenReturn(employeeId);
        when(employees.requireEmployee(tenant, employeeId)).thenReturn(new Employee(employeeId, "50001", "합성 사원", start, null, true, 4));
    }

    @Test
    void restoresOnlyTheAssignmentAndItsExactPreviousEnd() {
        var closed = period(predecessor, oldOrg, start, day, 3);
        var scheduled = period(added, newOrg, day, null, 0);
        event("{}", "\"rollback\":{\"sequence\":2,\"organization\":{\"previous\":" + period(predecessor, oldOrg, start, null, 2)
                + ",\"closed\":" + closed + ",\"added\":" + scheduled + "}}");
        when(assignments.assignments(tenant, employeeId)).thenReturn(List.of(
                new Assignment(added, employeeId, newOrg, "조직 이름 변경", day, null, "발령", 0),
                new Assignment(predecessor, employeeId, oldOrg, "원래 팀", start, day, "기존 소속", 3)));
        when(assignments.organizationActive(tenant, oldOrg)).thenReturn(true);
        when(assignments.closeAssignment(tenant, added, day, 0, actorId)).thenReturn(1);
        when(assignments.reviseAssignmentEnd(tenant, employeeId, predecessor, day, null, 3, actorId)).thenReturn(1);
        when(assignments.advanceVersion(tenant, employeeId, 4, actorId)).thenReturn(1);

        assertThat(cancel()).isEqualTo(appointment);

        var order = inOrder(assignments);
        order.verify(assignments).closeAssignment(tenant, added, day, 0, actorId);
        order.verify(assignments).reviseAssignmentEnd(tenant, employeeId, predecessor, day, null, 3, actorId);
        order.verify(assignments).advanceVersion(tenant, employeeId, 4, actorId);
        verifyNoInteractions(personnel);
    }

    @Test
    void preservesAnAlreadyBoundedPreviousPeriodEvenWhenItTouchesTheCancelledStart() {
        var bounded = period(predecessor, oldOrg, start, day, 2);
        event("{}", "\"rollback\":{\"sequence\":2,\"organization\":{\"previous\":" + bounded + ",\"closed\":" + bounded
                + ",\"added\":" + period(added, newOrg, day, null, 0) + "}}");
        when(assignments.assignments(tenant, employeeId)).thenReturn(List.of(
                new Assignment(added, employeeId, newOrg, "새 조직", day, null, "발령", 0),
                new Assignment(predecessor, employeeId, oldOrg, "원래 팀", start, day, "기존 소속", 2)));
        when(assignments.closeAssignment(tenant, added, day, 0, actorId)).thenReturn(1);
        when(assignments.advanceVersion(tenant, employeeId, 4, actorId)).thenReturn(1);

        assertThat(cancel()).isEqualTo(appointment);
        verify(assignments, never()).reviseAssignmentEnd(any(), any(), any(), any(), any(), anyLong(), any());
    }

    @Test
    void restoresOnlyTheChangedCodesAndPreservesCurrentUnrelatedFields() {
        codeEvent();
        byte[] photo = { 8, 9 };
        var birthday = day.minusYears(30);
        Stored current = new Stored(birthday, "현 직급", "후속 직책", "현 직무", "image/png", photo, 7);
        when(personnel.stored(tenant, employeeId)).thenReturn(current);
        Stored restored = new Stored(birthday, null, "후속 직책", "이전 직무", "image/png", photo, 8);
        when(personnel.save(tenant, employeeId, restored, 7, actorId)).thenReturn(1);

        assertThat(cancel()).isEqualTo(appointment);
        verify(personnel).save(tenant, employeeId, restored, 7, actorId);
        verifyNoInteractions(assignments);
    }

    @Test
    void rejectsLaterAppointmentsLegacySnapshotsChangedCodesAndDownstreamWork() {
        codeEvent();
        when(audits.latestConfirmation(tenant, employeeId)).thenReturn(UUID.randomUUID());
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        when(audits.latestConfirmation(tenant, employeeId)).thenReturn(appointment);
        event("{}", "\"jobName\":\"이전 모델\"");
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        codeEvent();
        when(audits.hasDownstreamWork(tenant, employeeId, day, null)).thenReturn(true);
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        when(audits.hasDownstreamWork(tenant, employeeId, day, null)).thenReturn(false);
        when(personnel.stored(tenant, employeeId)).thenReturn(new Stored(null, "현 직급", null, "후속 직무", null, null, 3));
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        verify(personnel, never()).save(any(), any(), any(), anyLong(), any());
        verifyNoInteractions(assignments);
    }

    @Test
    void rejectsCancelledOrPastRecordsAndPublicDemoWrites() {
        codeEvent();
        when(audits.cancelled(tenant, appointment)).thenReturn(true);
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        when(audits.cancelled(tenant, appointment)).thenReturn(false);
        when(commands.today()).thenReturn(day.plusDays(1));
        assertThatThrownBy(this::cancel).isInstanceOf(OrgException.class);
        environment.setActiveProfiles("public-demo");
        assertThatThrownBy(() -> service().cancel(admin, new EmployeeAppointmentService.Cancel(appointment, command, null)))
                .isInstanceOfSatisfying(OrgException.class, ex -> assertThat(ex.status()).isEqualTo(403));
        verifyNoInteractions(personnel, assignments);
    }

    private UUID cancel() {
        return service.cancel(admin, new EmployeeAppointmentService.Cancel(appointment, command, null));
    }

    private EmployeeAppointmentService service() {
        return new EmployeeAppointmentService(commands, mock(AppointmentTypes.class), audits, employees, assignments,
                mock(EmployeeOnboardingMapper.class), personnel, mock(PersonnelCategoryMapper.class), environment);
    }

    private void codeEvent() {
        event("{\"gradeName\":null,\"jobName\":\"이전 직무\"}",
                "\"gradeName\":\"현 직급\",\"jobName\":\"현 직무\",\"rollback\":{\"sequence\":2}");
    }

    private void event(String before, String afterProperties) {
        when(audits.confirmation(tenant, appointment)).thenReturn(new AppointmentMapper.Confirmation(employeeId, day,
                before, "{" + afterProperties + "}"));
    }

    private String period(UUID id, UUID org, LocalDate start, LocalDate end, long version) {
        return "{\"id\":\"%s\",\"organizationId\":\"%s\",\"start\":\"%s\",\"end\":%s,\"version\":%d}"
                .formatted(id, org, start, end == null ? "null" : "\"" + end + "\"", version);
    }
}
