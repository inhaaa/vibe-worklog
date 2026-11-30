package kr.tna;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.BulkData;
import kr.tna.org.EmployeeService;
import kr.tna.org.OrgBulkService;
import kr.tna.org.OrgData.EmployeeForm;
import kr.tna.org.OrgException;
import kr.tna.worktime.AttendanceMonthCloseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PayrollEmploymentBoundaryIT {
    private static final YearMonth MONTH = YearMonth.of(2024, 11);
    private static final String EMPLOYEE_NO = "PAY-BOUNDARY";
    private static final String EMPLOYEE_NAME = "합성 퇴사자";

    @Autowired EmployeeService employees;
    @Autowired OrgBulkService bulk;
    @Autowired AttendanceMonthCloseService closure;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        var fixture = DatabaseFixture.start();
        properties.add("spring.datasource.url", fixture::jdbcUrl);
        properties.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        properties.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        properties.add("tna.auth.url", fixture::jdbcUrl);
        properties.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        properties.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    @Test
    void movingMonthEndExitRequiresReopeningEvenWhenNovemberEmploymentDaysAreUnchanged() {
        var db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        var admin = seedAdmin(db);
        UUID tenant = admin.tenantId(), employee = UUID.randomUUID(), handoff = UUID.randomUUID();
        UUID closureId = UUID.randomUUID(), settlement = UUID.randomUUID();
        LocalDate joined = MONTH.atDay(1), originalExit = MONTH.atEndOfMonth(), nextExit = originalExit.plusDays(1);
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,left_on) VALUES (?,?,?,?,?,?)",
                tenant, employee, EMPLOYEE_NO, EMPLOYEE_NAME, joined, originalExit);
        db.update("""
                INSERT INTO tna.attendance_month_closure(tenant_id,id,month_start,version,status,reason,actor_account_id,actor_name,paid_leave_snapshot)
                VALUES (?,?,?,1,'CLOSED','합성 월 마감',?,'합성 담당자','[]')
                """, tenant, closureId, joined, admin.accountId());
        db.update("""
                INSERT INTO tna.leave_exit_settlement(tenant_id,employee_id,id,left_on,settlement_days,reason,prior_history_confirmed,created_by,snapshot)
                VALUES (?,?,?,?,0,'합성 퇴사 정산',true,?,'{}')
                """, tenant, employee, settlement, originalExit, admin.accountId());
        db.update("INSERT INTO tna.payroll_handoff(tenant_id,id,month_start,revision,closure_version,published_by,publisher_name) VALUES (?,?,?,1,1,?,'합성 담당자')",
                tenant, handoff, joined, admin.accountId());
        db.update("INSERT INTO tna.payroll_handoff_exit(tenant_id,handoff_id,employee_id,settlement_id,left_on) VALUES (?,?,?,?,?)",
                tenant, handoff, employee, settlement, originalExit);

        var individual = new EmployeeForm(EMPLOYEE_NO, EMPLOYEE_NAME, joined, nextExit, true, 0L, "합성 퇴사일 변경", UUID.randomUUID());
        var sheet = new BulkData.Form<>(UUID.randomUUID(), "합성 퇴사일 일괄 변경", List.of(
                new BulkData.EmployeeRow(UUID.randomUUID().toString(), employee, 0L, BulkData.Operation.UPDATE,
                        EMPLOYEE_NO, EMPLOYEE_NAME, joined, nextExit, true)));
        var singleError = assertThrows(OrgException.class, () -> employees.update(admin, employee, individual));
        var bulkError = assertThrows(OrgException.class, () -> bulk.employees(admin, sheet));
        for (var error : List.of(singleError, bulkError)) {
            assertEquals(409, error.status());
            assertTrue(error.getMessage().contains("2024-11 급여 인계가 발행되었습니다"), error.getMessage());
        }
        assertEquals(originalExit, employees.get(admin, employee).leftOn());
        assertEquals(0L, employees.get(admin, employee).version());

        UUID reopen = UUID.randomUUID();
        var reopened = closure.change(admin, new AttendanceMonthCloseService.Command(MONTH.toString(), "REOPEN", 1L, "합성 재개", reopen));
        assertEquals("OPEN", reopened.status());
        assertEquals(2L, reopened.version());
        assertEquals(handoff.toString(), db.queryForObject("""
                SELECT before_state->>'handoffId' FROM tna.org_audit_event WHERE tenant_id=? AND command_id=?
                """, String.class, tenant, reopen));

        assertEquals(employee, bulk.employees(admin, sheet).rows().getFirst().id());
        assertEquals(nextExit, employees.get(admin, employee).leftOn());
        assertEquals(originalExit, db.queryForObject("SELECT left_on FROM tna.payroll_handoff_exit WHERE tenant_id=? AND handoff_id=?",
                LocalDate.class, tenant, handoff));
    }

    private static TnaPrincipal seedAdmin(JdbcTemplate db) {
        UUID tenant = UUID.randomUUID(), employee = UUID.randomUUID(), account = UUID.randomUUID();
        var roles = Set.of("EMPLOYEE", "ATTENDANCE_ADMIN");
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 급여 경계 회사')",
                tenant, "PAY-BOUNDARY-" + tenant);
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,'PAY-ADMIN','합성 담당자',?)",
                tenant, employee, MONTH.atDay(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",
                tenant, account, employee, account + "@example.test", PasswordPolicy.passwordEncoder().encode("Synthetic payroll boundary 56!"));
        for (String role : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)",
                tenant, account, role);
        return new TnaPrincipal(tenant, account, employee, 1, roles, Instant.now());
    }
}
