package kr.tna;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.console.LocalDemoBootstrap;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Serves the organization workspace on one disposable PostgreSQL database for manual browser checks.
 * Uses the local demo entry (no login form) and adds a synthetic company tree to the demo company.
 * Stops when {@code <run-directory>/stop} appears or after two hours.
 */
public final class OrganizationWorkspaceBrowser {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: OrganizationWorkspaceBrowser <fresh-run-directory>");
        if (System.getenv("TNA_TEST_JDBC_URL") != null || System.getProperty("tna.test.jdbc-url") != null) {
            throw new IllegalArgumentException("The browser check requires a fixture-owned database.");
        }
        Path run = Path.of(args[0]).toAbsolutePath().normalize();
        Files.createDirectories(run);
        if (Files.exists(run.resolve("stop"))) throw new IllegalArgumentException("Choose a fresh run directory.");
        var database = DatabaseFixture.start();
        LocalDemoBootstrap.bootstrap(database.migrationDataSource());
        seed(new JdbcTemplate(database.adminDataSource()));
        var application = new SpringApplication(TnaApplication.class);
        application.addInitializers(context -> TestPropertyValues.of("spring.datasource.url=" + database.jdbcUrl(),
                "spring.datasource.username=" + DatabaseFixture.APP_USER, "spring.datasource.password=" + DatabaseFixture.APP_PASSWORD,
                "tna.auth.url=" + database.jdbcUrl(), "tna.auth.username=" + DatabaseFixture.AUTH_USER,
                "tna.auth.password=" + DatabaseFixture.AUTH_PASSWORD).applyTo(context));
        try (var app = application.run("--spring.config.location=classpath:/", "--spring.profiles.active=local,local-demo",
                "--server.address=127.0.0.1", "--server.port=0", "--tna.operator.enabled=false", "--tna.daily-batch.enabled=false")) {
            String url = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            System.out.println("ORGANIZATION_BROWSER_READY " + url + "/demo");
            long limit = System.nanoTime() + TimeUnit.HOURS.toNanos(2);
            while (!Files.exists(run.resolve("stop")) && System.nanoTime() < limit) Thread.sleep(1000);
        }
    }

    /** 데모 회사에 3단계 조직 계층, 소속 사원, 조직장 1명 */
    private static void seed(JdbcTemplate jdbc) {
        UUID tenant = LocalDemoLogin.TENANT_ID, account = LocalDemoLogin.ACCOUNT_ID;
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        UUID company = organization(jdbc, "20260001", "(주)워크로그", null, 1);
        UUID support = organization(jdbc, "20260002", "경영지원본부", company, 1);
        UUID people = organization(jdbc, "20260003", "인사팀", support, 1);
        organization(jdbc, "20260004", "재무팀", support, 2);
        UUID production = organization(jdbc, "20260005", "생산본부", company, 2);
        organization(jdbc, "20260006", "제조1팀", production, 1);
        organization(jdbc, "20260007", "품질팀", production, 2);
        organization(jdbc, "20260008", "연구소", company, 3);
        String[][] members = { { "E101", "김하늘" }, { "E102", "이도윤" }, { "E103", "박서연" } };
        UUID first = null;
        for (String[] person : members) {
            UUID employee = UUID.randomUUID();
            if (first == null) first = employee;
            jdbc.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on,active) VALUES (?,?,?,?,?,true)",
                    tenant, employee, person[0], person[1], today.minusYears(2));
            jdbc.update("""
                    INSERT INTO tna.employee_assignment(tenant_id,id,employee_id,organization_id,valid_from,reason,created_by,updated_by)
                    VALUES (?,?,?,?,?,'합성 소속',?,?)
                    """, tenant, UUID.randomUUID(), employee, people, today.minusYears(1), account, account);
        }
        jdbc.update("""
                INSERT INTO tna.organization_head_assignment(tenant_id,id,organization_id,employee_id,valid_from,reason,created_by,updated_by)
                VALUES (?,?,?,?,?,'합성 조직장',?,?)
                """, tenant, UUID.randomUUID(), support, first, today.minusMonths(6), account, account);
        UUID chart = UUID.randomUUID();
        jdbc.update("INSERT INTO tna.org_chart_version(tenant_id,id,name,valid_from,applied_at,created_by,updated_by) VALUES (?,?,'최초 조직도',?,CURRENT_TIMESTAMP,?,?)",
                tenant, chart, today.minusYears(1), account, account);
        jdbc.update("INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,parent_id,name,sort_order) SELECT tenant_id,?,id,parent_id,name,sort_order FROM tna.organization WHERE tenant_id=? AND active",
                chart, tenant);
    }

    private static UUID organization(JdbcTemplate jdbc, String code, String name, UUID parent, int order) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tna.organization(tenant_id,id,code,name,parent_id,sort_order,created_by,updated_by) VALUES (?,?,?,?,?,?,?,?)",
                LocalDemoLogin.TENANT_ID, id, code, name, parent, order, LocalDemoLogin.ACCOUNT_ID, LocalDemoLogin.ACCOUNT_ID);
        return id;
    }
}
