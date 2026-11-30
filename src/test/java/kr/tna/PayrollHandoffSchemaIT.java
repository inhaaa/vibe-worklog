package kr.tna;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class PayrollHandoffSchemaIT {
    @Test
    void payrollTablesUseForcedTenantIsolationAndAppendOnlyGrants() {
        var fixture = DatabaseFixture.start();
        var db = new JdbcTemplate(fixture.adminDataSource());
        assertEquals(3, db.queryForObject("""
                SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_policy p ON p.polrelid=c.oid AND p.polname='tenant_isolation'
                WHERE n.nspname='tna' AND c.relname IN ('payroll_handoff','payroll_handoff_exit','payroll_handoff_ack')
                  AND c.relrowsecurity AND c.relforcerowsecurity
                  AND pg_get_expr(p.polqual,c.oid) LIKE '%app.tenant_id%'
                  AND pg_get_expr(p.polwithcheck,c.oid) LIKE '%app.tenant_id%'
                  AND has_table_privilege('tna_app',c.oid,'SELECT')
                  AND has_table_privilege('tna_app',c.oid,'INSERT')
                  AND NOT has_any_column_privilege('tna_app',c.oid,'UPDATE')
                  AND NOT has_table_privilege('tna_app',c.oid,'DELETE,TRUNCATE')
                  AND NOT has_table_privilege('tna_auth',c.oid,'SELECT,INSERT')
                  AND NOT has_table_privilege('tna_operator',c.oid,'SELECT,INSERT')
                """, Integer.class));
        assertTrue(db.queryForObject("""
                SELECT pg_get_constraintdef(oid) LIKE '%PAYROLL_REVIEWER%'
                FROM pg_constraint WHERE conrelid='tna.role_grant'::regclass AND conname='role_grant_supported_role'
                """, Boolean.class));
        var app = new JdbcTemplate(fixture.appDataSource());
        for (String table : java.util.List.of("payroll_handoff", "payroll_handoff_exit", "payroll_handoff_ack")) {
            assertEquals(0, app.queryForObject("SELECT count(*) FROM tna." + table, Integer.class));
        }
    }
}
