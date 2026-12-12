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
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.Test;

class ProfileCompanyQueriesTest {
    @Test
    void selectingAnotherEmployeeThroughTheMyBatisProxyLoadsTheirDailyDetails() {
        var month = YearMonth.of(2026, 12);
        var clock = Clock.fixed(Instant.parse("2026-12-03T01:00:00Z"), ZoneOffset.UTC);
        var tenant = UUID.randomUUID();
        var actor = new TnaPrincipal(tenant, UUID.randomUUID(), UUID.randomUUID(), 1, Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), clock.instant());
        var first = new EmployeeRow(UUID.randomUUID(), "20260001", "첫 사원", "개발팀", "EMPLOYED");
        var selected = new EmployeeRow(UUID.randomUUID(), "20260002", "둘째 사원", "개발팀", "EMPLOYED");

        // 목록과 달리 단건은 MyBatis의 JDK 프록시가 EmployeeRow로 직접 형변환한다.
        var config = new Configuration();
        config.addMapper(ProfileCompanyMapper.class);
        var session = mock(SqlSession.class);
        when(session.getConfiguration()).thenReturn(config);
        String prefix = ProfileCompanyMapper.class.getName() + ".";
        when(session.<EmployeeRow>selectList(eq(prefix + "employees"), any())).thenReturn(List.of(first, selected));
        when(session.<EmployeeRow>selectOne(eq(prefix + "employee"), any())).thenReturn(selected);
        when(session.<String>selectList(eq(prefix + "roles"), any())).thenReturn(List.of("ATTENDANCE_ADMIN"));
        var mapper = config.getMapper(ProfileCompanyMapper.class, session);
        var company = mock(CompanyReadAccess.class);
        when(company.read(eq(actor), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        var worktime = mock(WorktimeService.class);
        var day = new DayView(null, null, selected.id(), selected.employeeNo(), selected.employeeName(), month.atDay(2),
                0, "CALC-4", null, null, false, null, false, 0, 0L, true);
        var arrival = Instant.parse("2026-12-02T00:00:00Z");
        when(worktime.companyMonth(actor, List.of(first.id(), selected.id()), selected.id(), month))
                .thenReturn(new CompanyMonth(Map.of(), List.of(new CompanyDay(day, arrival, null))));
        var queries = new ProfileCompanyQueries(null, company, mapper, worktime, clock, null);

        var page = queries.attendance(actor, month, null, selected.id(), 0, "").attendance();

        assertEquals(selected.id(), page.employeeId());
        assertEquals(selected.employeeNo(), page.selectedEmployee().employeeNo());
        assertEquals(month.atDay(2), page.days().getFirst().workDate());
        assertEquals(arrival, page.days().getFirst().effectiveIn());
    }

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
