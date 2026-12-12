package kr.tna.worktime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.CompanyReadAccess;
import kr.tna.org.EmployeeAdminMapper;
import kr.tna.org.OrgData.Employee;
import kr.tna.worktime.WorktimeData.CompanyTotals;
import kr.tna.worktime.WorktimeMapper.MonthDayRow;
import kr.tna.worktime.WorktimeMapper.ResultRow;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class CompanyAttendanceMonthTest {
    private static final long HOUR = 3_600_000L;
    private final UUID first = UUID.randomUUID(), second = UUID.randomUUID(), third = UUID.randomUUID();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-15T01:00:00Z"), ZoneOffset.UTC);
    private final TnaPrincipal actor = new TnaPrincipal(UUID.randomUUID(), UUID.randomUUID(), first, 1,
            Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"), clock.instant());
    private final WorktimeMapper mapper = mock(WorktimeMapper.class);
    private final EmployeeAdminMapper employees = mock(EmployeeAdminMapper.class);
    private final CompanyReadAccess company = mock(CompanyReadAccess.class);
    private final ClockService clocks = new ClockService(null, null, null, clock);
    private final WorktimeService service = new WorktimeService(mapper, employees, clocks, null, company, null, clock, null);
    private final YearMonth month = YearMonth.of(2026, 12);
    private final LocalDate start = month.atDay(1), end = month.atEndOfMonth();

    @Test
    void totalsUseTheScheduleAndOnlyCurrentConfirmedWorkWithOneReadPerInput() {
        var ids = List.of(first, second, third);
        var firstDay = day(first, start, "WORKDAY", "FIXED", null, null);
        var selective = day(first, start.plusDays(1), "WORKDAY", "SELECTIVE", 360, null);
        var holiday = day(first, start.plusDays(2), "HOLIDAY", "FIXED", null, null);
        var zero = day(third, start, "WORKDAY", "FIXED", null, null);
        stub(ids, List.of(firstDay, selective, holiday, day(second, start, "WORKDAY", "FIXED", null, null), zero),
                List.of(result(firstDay, 7 * HOUR, true), result(selective, 5 * HOUR, false), result(zero, 0, true)));

        var result = service.companyMonth(actor, ids, first, month);

        assertEquals(new CompanyTotals(14 * HOUR, 7 * HOUR, 7 * HOUR), result.totals().get(first));
        assertEquals(new CompanyTotals(8 * HOUR, null, null), result.totals().get(second));
        assertEquals(new CompanyTotals(8 * HOUR, 0L, 8 * HOUR), result.totals().get(third));
        assertEquals(List.of(start, start.plusDays(1), start.plusDays(2)), result.days().stream().map(d -> d.day().workDate()).toList());
        assertFalse(result.days().get(1).day().current());
        verify(employees).getMany(actor.tenantId(), ids);
        verify(mapper).companyMonthDays(actor.tenantId(), ids, start, end);
        verify(mapper).companyLatestDays(actor.tenantId(), ids, start, end);
        verify(mapper).closedMonths(actor.tenantId(), start, end);
        verifyNoMoreInteractions(mapper, employees);
    }

    @Test
    void projectsApprovedCorrectionBeforeRecalculationAndKeepsUnconfirmedScheduleUnknown() {
        Instant sourceIn = Instant.parse("2026-12-01T00:00:00Z");
        Instant effectiveOut = Instant.parse("2026-12-01T09:00:00Z");
        String events = """
                [{"id":"%s","kind":"IN","occurredAt":"%s","workDate":"%s"}]
                """.formatted(UUID.randomUUID(), sourceIn, start);
        String correction = """
                {"effectId":"%s","requestId":"%s","inAction":"KEEP","outAction":"SET","requestedOutAt":"%s","beforeSnapshot":%s,"validatedInputRefs":"[]"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), effectiveOut,
                tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString("{\"events\":" + events + "}"));
        var row = day(first, start, "UNCONFIRMED", "FIXED", null, correction);
        stub(List.of(first), List.of(row), List.of());

        var result = service.companyMonth(actor, List.of(first), first, month);

        assertEquals(new CompanyTotals(null, null, null), result.totals().get(first));
        var day = result.days().getFirst();
        assertFalse(day.day().current());
        assertEquals(sourceIn, day.effectiveIn());
        assertEquals(effectiveOut, day.effectiveOut());
    }

    @Test
    void bulkMapperBindsTheTenantAndAListOfEmployeeIds() {
        var configuration = new Configuration();
        configuration.addMapper(WorktimeMapper.class);
        var parameters = Map.of("tenantId", actor.tenantId(), "employeeIds", List.of(first, second),
                "from", start, "through", end, "to", end);
        for (var name : List.of("companyMonthDays", "companyLatestDays")) {
            var bound = configuration.getMappedStatement(WorktimeMapper.class.getName() + "." + name).getBoundSql(parameters);
            var sql = bound.getSql().replaceAll("\\s+", " ");
            assertTrue(sql.contains("tenant_id=?"));
            assertTrue(sql.matches(".*IN \\( ?\\? ?, ?\\? ?\\).*"));
            assertEquals(2, bound.getParameterMappings().stream()
                    .filter(p -> p.getProperty().equals("id") || p.getProperty().startsWith("__frch_id_")).count());
        }
    }

    @Test
    void monthExecutionSkipsCurrentResultsAndNeverTouchesTheNextDay() {
        var ids = List.of(first);
        var firstDay = day(first, start, "WORKDAY", "FIXED", null, null);
        var secondDay = day(first, start.plusDays(1), "WORKDAY", "FIXED", null, null);
        var person = new Employee(first, "E01", "합성 사원", start.minusDays(1), null, true, 1);
        when(mapper.companyMonthDays(actor.tenantId(), ids, start, start)).thenReturn(List.of(firstDay, secondDay));
        when(mapper.companyLatestDays(actor.tenantId(), ids, start, start)).thenReturn(List.of(result(firstDay, 8 * HOUR, true)));

        assertEquals(new WorktimeService.MonthlyCounts(0, 1), service.calculateMonthly(actor, List.of(person), start, start));
        verify(mapper).companyMonthDays(actor.tenantId(), ids, start, start);
        verify(mapper).companyLatestDays(actor.tenantId(), ids, start, start);
        verifyNoMoreInteractions(mapper);
    }

    private void stub(List<UUID> ids, List<MonthDayRow> rows, List<ResultRow> results) {
        when(company.read(eq(actor), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(employees.getMany(actor.tenantId(), ids)).thenReturn(ids.stream()
                .map(id -> new Employee(id, "E01", "합성 사원", start.minusDays(1), null, true, 1)).toList());
        when(mapper.companyMonthDays(actor.tenantId(), ids, start, end)).thenReturn(rows);
        when(mapper.companyLatestDays(actor.tenantId(), ids, start, end)).thenReturn(results);
    }

    private MonthDayRow day(UUID id, LocalDate date, String kind, String mode, Integer standardMinutes, String correction) {
        return new MonthDayRow(id, date, 0, 0, UUID.randomUUID(), true, LocalTime.of(9, 0), LocalTime.of(18, 0),
                """
                [{"startTime":"12:00:00","endTime":"13:00:00"}]
                """, mode, null, null, standardMinutes, "CALENDAR_MONTH", UUID.randomUUID(), kind, null, correction, null,
                null, null, null, null, false, false, false);
    }

    private ResultRow result(MonthDayRow row, long actual, boolean current) {
        var snapshot = MonthEndReviewQueries.snapshot(clocks, row);
        String source = current ? WorktimeService.source(snapshot, start.minusDays(1), null, null, null, List.of(), List.of()) : "stale";
        return new ResultRow(UUID.randomUUID(), UUID.randomUUID(), row.employeeId(), row.workDate(), 1, 0, 0, source,
                "CALC-4", "CALCULATED", 8 * HOUR, null, actual, null, null, null, null, null, null, null, null,
                null, null, 0, 0, row.dayKind(), "[]", clock.instant());
    }
}
