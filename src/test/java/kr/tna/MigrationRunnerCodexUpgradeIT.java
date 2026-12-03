package kr.tna;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kr.tna.common.config.MigrationRunner;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigrationRunnerCodexUpgradeIT {
    @Test
    void originalCodexV51UpgradesInPlaceAndKeepsRepresentativeEntityJobsAndChartNodes() throws Exception {
        var fixture = DatabaseFixture.start();
        var cluster = new JdbcTemplate(fixture.adminDataSource());
        String database = "tna_codex_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(database.matches("tna_codex_upgrade_[0-9a-f]{32}"));
        String url = fixture.jdbcUrl().replace("/" + DatabaseFixture.DATABASE_NAME, "/" + database);
        assertNotEquals(fixture.jdbcUrl(), url);
        var admin = fixture.unpooledAdminDataSource();
        var db = new JdbcTemplate(new DriverManagerDataSource(url, admin.getUsername(), admin.getPassword()));
        var migration = new DriverManagerDataSource(url, DatabaseFixture.MIGRATION_USER, DatabaseFixture.MIGRATION_PASSWORD);
        cluster.execute("CREATE DATABASE " + database);
        try {
            cluster.execute("REVOKE ALL ON DATABASE " + database + " FROM PUBLIC");
            cluster.execute("GRANT CONNECT ON DATABASE " + database + " TO tna_migration,tna_app,tna_auth,tna_operator");
            cluster.execute("GRANT CREATE ON DATABASE " + database + " TO tna_migration");
            db.execute("GRANT USAGE,CREATE ON SCHEMA public TO tna_migration");

            var common = Flyway.configure().dataSource(migration)
                    .locations("classpath:db/migration").target("50").load().migrate();
            assertTrue(common.success);
            assertEquals(50, common.migrationsExecuted);
            // Only this fixture step sees the original V51 by itself. Runtime validates the full history.
            var legacy = Flyway.configure().dataSource(migration).locations("classpath:db/migration-codex-v51")
                    .ignoreMigrationPatterns("versioned:missing").target("51").load().migrate();
            assertTrue(legacy.success);
            assertEquals(1, legacy.migrationsExecuted);
            var originalHistory = db.queryForMap("""
                    SELECT description,script,checksum,installed_by
                    FROM public.flyway_schema_history WHERE version='51' AND success
                    """);
            assertEquals("V51__organization_master_data.sql", originalHistory.get("script"));

            UUID tenant = UUID.randomUUID();
            UUID employee = UUID.randomUUID();
            UUID account = UUID.randomUUID();
            UUID job = UUID.randomUUID();
            UUID root = UUID.randomUUID();
            UUID child = UUID.randomUUID();
            seed(db, tenant, employee, account, job, root, child);

            var environment = Map.of("TNA_JDBC_URL", url.split("\\?", 2)[0],
                    "TNA_MIGRATION_DB_PASSWORD", DatabaseFixture.MIGRATION_PASSWORD);
            var upgraded = MigrationRunner.migrate(environment);
            assertTrue(upgraded.success);
            assertEquals(2, upgraded.migrationsExecuted);
            assertEquals(List.of("51", "51.1", "52"), db.queryForList("""
                    SELECT version FROM public.flyway_schema_history
                    WHERE success AND version IN ('51','51.1','52') ORDER BY installed_rank
                    """, String.class));
            assertEquals(originalHistory, db.queryForMap("""
                    SELECT description,script,checksum,installed_by
                    FROM public.flyway_schema_history WHERE version='51' AND success
                    """));

            assertEquals("합성 법인", db.queryForObject("SELECT name FROM tna.legal_entity WHERE tenant_id=?",
                    String.class, tenant));
            assertEquals("CORP-INTERNAL", db.queryForObject("SELECT code FROM tna.legal_entity WHERE tenant_id=?",
                    String.class, tenant));
            assertTrue(db.queryForObject("""
                    SELECT business_number IS NULL AND representative_name IS NULL
                    FROM tna.legal_entity WHERE tenant_id=?
                    """, Boolean.class, tenant));
            assertEquals(job, db.queryForObject("SELECT id FROM tna.job WHERE tenant_id=? AND code='DEV-01'",
                    UUID.class, tenant));
            assertEquals("기준 개발", db.queryForObject("SELECT name FROM tna.job WHERE tenant_id=? AND id=?",
                    String.class, tenant, job));
            assertEquals("배정 당시 개발", db.queryForObject("""
                    SELECT job_name FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?
                    """, String.class, tenant, employee));
            assertEquals(job, db.queryForObject("""
                    SELECT legacy_job_id FROM tna.employee_personnel WHERE tenant_id=? AND employee_id=?
                    """, UUID.class, tenant, employee));
            assertEquals("보존 회사", db.queryForObject("SELECT display_name FROM platform.tenant_registry WHERE id=?",
                    String.class, tenant));

            var snapshot = db.queryForMap("""
                    SELECT id,name,valid_from::text AS valid_from,applied_at IS NOT NULL AS applied
                    FROM tna.org_chart_version WHERE tenant_id=?
                    """, tenant);
            assertEquals("최초 조직도", snapshot.get("name"));
            assertEquals("2026-01-05", snapshot.get("valid_from"));
            assertEquals(true, snapshot.get("applied"));
            var nodes = db.queryForList("""
                    SELECT organization_id,parent_id,name,sort_order FROM tna.org_chart_node
                    WHERE tenant_id=? AND version_id=? ORDER BY name
                    """, tenant, snapshot.get("id"));
            assertEquals(2, nodes.size());
            assertTrue(nodes.stream().anyMatch(node -> child.equals(node.get("organization_id"))
                    && root.equals(node.get("parent_id")) && "제품팀".equals(node.get("name"))
                    && Integer.valueOf(0).equals(node.get("sort_order"))));
            assertTrue(nodes.stream().anyMatch(node -> root.equals(node.get("organization_id"))
                    && node.get("parent_id") == null && "본부".equals(node.get("name"))));

            verifyApplicationAccess(url, tenant, employee, job);

            var replay = MigrationRunner.migrate(environment);
            assertTrue(replay.success);
            assertEquals(0, replay.migrationsExecuted);
            assertEquals(snapshot.get("id"), db.queryForObject(
                    "SELECT id FROM tna.org_chart_version WHERE tenant_id=?", UUID.class, tenant));
            assertEquals(job, db.queryForObject("SELECT id FROM tna.job WHERE tenant_id=? AND code='DEV-01'",
                    UUID.class, tenant));
        } finally {
            cluster.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    private static void verifyApplicationAccess(String url, UUID tenant, UUID employee, UUID job) throws Exception {
        var app = new DriverManagerDataSource(url, DatabaseFixture.APP_USER, DatabaseFixture.APP_PASSWORD);
        try (var connection = app.getConnection(); var statement = connection.createStatement();
                var context = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            for (UUID tenantContext : List.of(UUID.randomUUID(), tenant)) {
                context.setString(1, tenantContext.toString());
                context.execute();
                try (var rows = statement.executeQuery("SELECT id FROM tna.job")) {
                    assertEquals(tenantContext.equals(tenant), rows.next());
                    if (tenantContext.equals(tenant)) {
                        assertEquals(job, rows.getObject(1, UUID.class));
                        assertFalse(rows.next());
                    }
                }
            }
            try (var update = connection.prepareStatement("""
                    UPDATE tna.employee_personnel SET job_name=NULL
                    WHERE tenant_id=? AND employee_id=?
                    """)) {
                update.setObject(1, tenant);
                update.setObject(2, employee);
                assertEquals(1, update.executeUpdate());
            }
        }
    }

    private static void seed(JdbcTemplate db, UUID tenant, UUID employee, UUID account, UUID job, UUID root, UUID child) {
        db.update("INSERT INTO platform.tenant_registry (id,company_code,display_name) VALUES (?,?,'보존 회사')",
                tenant, "CODEX-UPGRADE-" + tenant);
        db.update("""
                INSERT INTO tna.employee (tenant_id,id,employee_no,display_name,joined_on)
                VALUES (?,?,'E01','합성 사원',DATE '2026-01-01')
                """, tenant, employee);
        db.update("""
                INSERT INTO tna.tenant_account (tenant_id,id,employee_id,email,password_hash)
                VALUES (?,?,?,'upgrade@example.test','synthetic-upgrade-hash')
                """, tenant, account, employee);
        db.update("""
                INSERT INTO tna.legal_entity (tenant_id,name,code,created_by,updated_by)
                VALUES (?,'합성 법인','CORP-INTERNAL',?,?)
                """, tenant, account, account);
        db.update("""
                INSERT INTO tna.job_definition (tenant_id,id,code,name,created_by,updated_by)
                VALUES (?,?,'DEV-01','기준 개발',?,?)
                """, tenant, job, account, account);
        db.update("""
                INSERT INTO tna.employee_personnel (tenant_id,employee_id,job_name,job_id,version,updated_by)
                VALUES (?,?,'배정 당시 개발',?,1,?)
                """, tenant, employee, job, account);
        db.update("""
                INSERT INTO tna.organization (tenant_id,id,code,name,parent_id,created_at,created_by,updated_by)
                VALUES (?,?,'ROOT','본부',NULL,TIMESTAMPTZ '2026-01-04 16:00:00+00',?,?),
                       (?,?,'PRODUCT','제품팀',?,TIMESTAMPTZ '2026-01-06 00:00:00+00',?,?)
                """, tenant, root, account, account, tenant, child, root, account, account);
    }
}
