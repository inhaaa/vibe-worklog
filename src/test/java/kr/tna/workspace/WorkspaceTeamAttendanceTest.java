package kr.tna.workspace;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.clock.ClockData.DaySnapshot;
import kr.tna.clock.ClockData.Event;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.OrgException;
import kr.tna.workspace.WorkspaceTeamAttendanceMapper.Leave;
import kr.tna.workspace.WorkspaceTeamAttendanceMapper.Member;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkspaceTeamAttendanceTest {
    private final LocalDate today = LocalDate.of(2026, 12, 2);
    private final Instant now = Instant.parse("2026-12-02T09:30:00Z");
    private final UUID memberId = UUID.randomUUID();
    private final TnaPrincipal actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            1L, Set.of("EMPLOYEE"), now);
    private final BusinessCommands commands = mock(BusinessCommands.class);
    private final CompanyReadAccess company = mock(CompanyReadAccess.class);
    private final WorkspaceTeamAttendanceMapper mapper = mock(WorkspaceTeamAttendanceMapper.class);
    private final ClockService clocks = mock(ClockService.class);
    private final WorkspaceTeamAttendance service = new WorkspaceTeamAttendance(commands, company, mapper, clocks, Clock.fixed(now, ZoneOffset.UTC));
    private final Event in = new Event(UUID.randomUUID(), "IN", Instant.parse("2026-12-02T00:00:00Z"), today);
    private final Event out = new Event(UUID.randomUUID(), "OUT", Instant.parse("2026-12-02T09:00:00Z"), today);

    @BeforeEach
    void readTeamUnderSharedEmployeeAuthorization() {
        when(commands.readShared(eq(actor), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(mapper.members(actor.tenantId(), actor.employeeId(), today)).thenReturn(List.of(new Member(memberId, "합성 팀원")));
    }

    @Test
    void validSourceAndEffectiveCorrectionPairsBothShowCompletedCheckout() {
        var pair = List.of(in, out);
        assertEquals("퇴근 완료", project(pair, pair).attendanceLabel());
        assertEquals("퇴근 완료", project(List.of(in), pair).attendanceLabel());
        assertEquals("근무 중", project(List.of(in), List.of(in)).attendanceLabel());
    }

    @Test
    void invalidPairKeepsReviewWarningButPeerLeaveDetailsRequireLiveCompanyAccess() {
        var duplicate = new Event(UUID.randomUUID(), "OUT", out.occurredAt().plusSeconds(60), today);
        when(mapper.leaves(actor.tenantId(), actor.employeeId(), today))
                .thenReturn(List.of(new Leave(memberId, 0.5, "AM", "합성 휴가")));
        var events = List.of(in, out, duplicate);

        var entry = project(events, events);

        assertEquals("확인 필요", entry.attendanceLabel());
        assertEquals(List.of(new WorkspaceHomeData.LeaveStatus(true, "AM", "휴가")), entry.requests());
        verifyNoInteractions(company);

        var admin = new TnaPrincipal(actor.tenantId(), actor.accountId(), actor.employeeId(), 1L,
                Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), now);
        when(company.read(eq(admin), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get())
                .thenThrow(OrgException.forbidden());
        assertEquals(List.of(new WorkspaceHomeData.LeaveStatus(true, "AM", "합성 휴가")),
                service.forHome(admin, today).entries().getFirst().requests());
        when(commands.readShared(eq(admin), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        assertEquals(entry.requests(), service.forHome(admin, today).entries().getFirst().requests());
    }

    private WorkspaceTeamAttendance.Entry project(List<Event> raw, List<Event> effective) {
        when(clocks.snapshot(actor.tenantId(), memberId, today)).thenReturn(new DaySnapshot(memberId, today, raw,
                null, null, null, "UNCONFIRMED", 0L, 0L, null, "fixture", effective));
        return service.forHome(actor, today).entries().getFirst();
    }
}
