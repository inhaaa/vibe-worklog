package kr.tna.workspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.worktime.WorktimeData.CompanyDay;
import kr.tna.worktime.WorktimeData.CompanyMonth;
import kr.tna.worktime.WorktimeData.CompanyTotals;
import kr.tna.worktime.WorktimeData.DayView;
import kr.tna.worktime.WorktimeService;
import kr.tna.workspace.ProfileCompanyData.EmployeeRow;
import org.junit.jupiter.api.Test;

class ProfileCompanyQueriesTest {
    @Test
    void onlyACurrentAttendanceAdminReceivesTheEffectiveTimes() {
        var clock = Clock.fixed(Instant.parse("2026-12-03T01:00:00Z"), ZoneOffset.UTC);
        var month = YearMonth.of(2026, 12);
        var tenant = UUID.randomUUID();
        var employee = new EmployeeRow(UUID.randomUUID(), "E01", "합성 사원", "합성 소속", "EMPLOYED");
        var company = mock(CompanyReadAccess.class);
        var mapper = mock(ProfileCompanyMapper.class);
        var worktime = mock(WorktimeService.class);
        var queries = new ProfileCompanyQueries(null, company, mapper, worktime, clock, null);
        var time = Instant.parse("2026-12-01T00:00:00Z");
        var day = new DayView(null, null, employee.id(), employee.employeeNo(), employee.employeeName(), month.atDay(1),
                0, "CALC-4", null, null, false, null, false, 0, 0L, true);
        var overview = new CompanyMonth(Map.of(employee.id(), new CompanyTotals(8L, 7L, 1L)), List.of(new CompanyDay(day, time, null)));
        when(mapper.employees(tenant, month.atDay(3), null, "", 0)).thenReturn(List.of(employee));
        when(company.read(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());

        for (var role : List.of("ATTENDANCE_ADMIN", "COMPANY_REPRESENTATIVE")) {
            var actor = new TnaPrincipal(tenant, UUID.randomUUID(), UUID.randomUUID(), 1, Set.of("EMPLOYEE", role), clock.instant());
            when(worktime.companyMonth(actor, List.of(employee.id()), employee.id(), month)).thenReturn(overview);
            when(mapper.roles(tenant, actor.accountId())).thenReturn(List.of("ATTENDANCE_ADMIN"));
            var page = queries.attendance(actor, month, null, null, 0, "");
            assertEquals(1L, page.attendance().employees().getFirst().remainingMillis());
            assertEquals("EMPLOYED", page.attendance().employees().getFirst().employmentStatus());
            assertEquals("ATTENDANCE_ADMIN".equals(role) ? time : null, page.attendance().days().getFirst().effectiveIn());
        }
    }
}
