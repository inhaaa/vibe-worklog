package kr.tna.org;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.UUID;
import javax.sql.DataSource;
import kr.tna.common.tenant.TenantTransactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 매일 00:05 서울: 시작일이 된 조직도 버전을 회사별로 적용한다. 실패하면 이유를 버전에 남기고 다음 날 다시 시도한다. */
@Component
@ConditionalOnProperty(name = "tna.daily-batch.enabled", havingValue = "true", matchIfMissing = true)
public class OrgChartApplyBatch {
    private static final Logger LOG = LoggerFactory.getLogger(OrgChartApplyBatch.class);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final JdbcTemplate registry;
    private final JdbcTemplate jdbc;
    private final TenantTransactions transactions;
    private final OrgChartService charts;
    private final Clock clock;

    // 회사 목록은 회사 코드 조회 정책이 있는 인증 연결로 읽는다(DailyAttendanceBatch와 같은 방식).
    public OrgChartApplyBatch(@Qualifier("dataSource") DataSource dataSource, @Qualifier("authDataSource") DataSource authDataSource,
            TenantTransactions transactions, OrgChartService charts, Clock clock) {
        this.registry = new JdbcTemplate(authDataSource); this.jdbc = new JdbcTemplate(dataSource);
        this.transactions = transactions; this.charts = charts; this.clock = clock;
    }

    @Scheduled(cron = "0 5 0 * * *", zone = "Asia/Seoul")
    public void nightly() {
        run(registry.queryForList("SELECT id FROM platform.tenant_registry WHERE active ORDER BY id", UUID.class));
    }

    /** @return 적용한 회사 수 */
    public int run(Collection<UUID> tenants) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        int applied = 0;
        for (UUID tenant : tenants) {
            try {
                boolean done = transactions.execute(tenant, () -> {
                    // 담당자 명령과 같은 회사 잠금으로 동시 저장과 겹치지 않게 한다.
                    jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text),0))", Object.class, tenant);
                    var due = charts.due(tenant, today);
                    if (due == null) return false;
                    UUID actor = due.updatedBy() != null ? due.updatedBy() : due.createdBy();
                    charts.apply(tenant, due.id(), actor);
                    return true;
                });
                if (done) applied++;
            } catch (OrgException failure) {
                transactions.execute(tenant, () -> {
                    var due = charts.due(tenant, today);
                    if (due != null) charts.markFailed(tenant, due.id(), failure.getMessage());
                    return null;
                });
                LOG.warn("event=org_chart_apply outcome=failed tenant={}", tenant);
            } catch (RuntimeException failure) {
                LOG.warn("event=org_chart_apply outcome=error tenant={} cause={}", tenant, failure.getClass().getSimpleName());
            }
        }
        LOG.info("event=org_chart_apply outcome=completed applied={}", applied);
        return applied;
    }
}
