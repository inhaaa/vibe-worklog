package kr.tna.payroll;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import kr.tna.payroll.PayrollHandoffData.Receipt;
import kr.tna.payroll.PayrollHandoffData.Status;
import kr.tna.payroll.PayrollHandoffData.Summary;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface PayrollHandoffMapper {
    record SummaryRow(UUID id, LocalDate monthStart, long revision, UUID closureId, long closureVersion,
            Instant closedAt, UUID publishedBy, String publisherName, Instant publishedAt, long employeeCount,
            long exitCount, Status status, UUID receivedBy, String receiverName, Instant receivedAt) {
        Summary summary() {
            var receipt = receivedBy == null ? null : new Receipt(receivedBy, receiverName, receivedAt, revision);
            return new Summary(id, YearMonth.from(monthStart).toString(), revision, closureId, closureVersion, closedAt,
                    publishedBy, publisherName, publishedAt, employeeCount, exitCount, status, receipt);
        }
    }

    record ExitCandidate(UUID employeeId, String employeeNo, String employeeName, LocalDate leftOn,
            UUID settlementId, LocalDate settledLeftOn) { }
    record StoredExit(UUID employeeId, LocalDate leftOn, UUID settlementId, Instant settledAt,
            BigDecimal settlementDays, String snapshot) { }

    // History is derived from the append-only documents and the current closure and personnel roster.
    String SUMMARY = """
            SELECT h.id,h.month_start,h.revision,c.id AS closure_id,h.closure_version,c.changed_at AS closed_at,
                   h.published_by,h.publisher_name,h.published_at,
                   (SELECT count(DISTINCT r.employee_id) FROM tna.attendance_month_export_row r
                    WHERE r.tenant_id=h.tenant_id AND r.closure_id=c.id) AS employee_count,
                   (SELECT count(*) FROM tna.payroll_handoff_exit x
                    WHERE x.tenant_id=h.tenant_id AND x.handoff_id=h.id) AS exit_count,
                   CASE
                     WHEN EXISTS (SELECT 1 FROM tna.payroll_handoff newer WHERE newer.tenant_id=h.tenant_id
                         AND newer.month_start=h.month_start AND newer.revision>h.revision) THEN 'SUPERSEDED'
                     WHEN current_close.version<>h.closure_version OR current_close.status<>'CLOSED'
                       OR EXISTS (
                           SELECT 1 FROM tna.employee e
                           WHERE e.tenant_id=h.tenant_id AND e.left_on>=h.month_start
                             AND e.left_on<h.month_start+interval '1 month'
                             AND NOT EXISTS (SELECT 1 FROM tna.payroll_handoff_exit x WHERE x.tenant_id=e.tenant_id
                                 AND x.handoff_id=h.id AND x.employee_id=e.id AND x.left_on=e.left_on)
                       ) OR EXISTS (
                           SELECT 1 FROM tna.payroll_handoff_exit x JOIN tna.employee e
                             ON e.tenant_id=x.tenant_id AND e.id=x.employee_id
                           WHERE x.tenant_id=h.tenant_id AND x.handoff_id=h.id AND x.left_on IS DISTINCT FROM e.left_on
                       ) THEN 'STALE'
                     WHEN a.received_by IS NOT NULL THEN 'RECEIVED'
                     ELSE 'WAITING'
                   END AS status,a.received_by,a.receiver_name,a.received_at
            FROM tna.payroll_handoff h
            JOIN tna.attendance_month_closure c ON c.tenant_id=h.tenant_id AND c.month_start=h.month_start
                AND c.version=h.closure_version
            JOIN LATERAL (
                SELECT v.version,v.status FROM tna.attendance_month_closure v
                WHERE v.tenant_id=h.tenant_id AND v.month_start=h.month_start ORDER BY v.version DESC LIMIT 1
            ) current_close ON true
            LEFT JOIN tna.payroll_handoff_ack a ON a.tenant_id=h.tenant_id AND a.handoff_id=h.id
            WHERE h.tenant_id=#{tenantId}
            """;

    @Select("SELECT display_name FROM platform.tenant_registry WHERE id=#{tenantId}")
    String companyName(@Param("tenantId") UUID tenantId);

    @Select("SELECT * FROM (" + SUMMARY + """
                AND (CAST(#{monthStart} AS date) IS NULL OR h.month_start=#{monthStart})
            ) candidates
            WHERE CAST(#{status} AS text) IS NULL OR status=#{status}
            ORDER BY month_start DESC,revision DESC LIMIT #{limit} OFFSET #{offset}
            """)
    List<SummaryRow> list(@Param("tenantId") UUID tenantId, @Param("monthStart") LocalDate monthStart,
            @Param("status") String status, @Param("limit") int limit, @Param("offset") int offset);

    @Select(SUMMARY + " AND h.id=#{handoffId}")
    SummaryRow find(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId);

    @Select("""
            SELECT e.id AS employee_id,e.employee_no,e.display_name AS employee_name,e.left_on,
                   s.id AS settlement_id,s.left_on AS settled_left_on
            FROM tna.employee e
            LEFT JOIN tna.leave_exit_settlement s ON s.tenant_id=e.tenant_id AND s.employee_id=e.id
            WHERE e.tenant_id=#{tenantId} AND e.left_on>=#{monthStart} AND e.left_on<#{followingMonth}
            ORDER BY e.id
            """)
    List<ExitCandidate> exitCandidates(@Param("tenantId") UUID tenantId, @Param("monthStart") LocalDate monthStart,
            @Param("followingMonth") LocalDate followingMonth);

    @Select("""
            SELECT x.employee_id,x.left_on,x.settlement_id,s.created_at AS settled_at,s.settlement_days,s.snapshot::text AS snapshot
            FROM tna.payroll_handoff_exit x
            JOIN tna.leave_exit_settlement s ON s.tenant_id=x.tenant_id AND s.id=x.settlement_id
                  AND s.employee_id=x.employee_id AND s.left_on=x.left_on
            WHERE x.tenant_id=#{tenantId} AND x.handoff_id=#{handoffId}
            ORDER BY x.left_on,x.employee_id
            """)
    List<StoredExit> storedExits(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId);

    @Select("""
            SELECT id FROM tna.payroll_handoff
            WHERE tenant_id=#{tenantId} AND month_start=#{monthStart} AND closure_version=#{closureVersion}
            """)
    UUID publishedId(@Param("tenantId") UUID tenantId, @Param("monthStart") LocalDate monthStart,
            @Param("closureVersion") long closureVersion);

    @Insert("""
            INSERT INTO tna.payroll_handoff(tenant_id,id,month_start,revision,closure_version,published_by,publisher_name)
            SELECT a.tenant_id,#{handoffId},#{monthStart},coalesce(
                (SELECT max(h.revision) FROM tna.payroll_handoff h WHERE h.tenant_id=a.tenant_id AND h.month_start=#{monthStart}),0)+1,
                #{closureVersion},a.id,e.display_name
            FROM tna.tenant_account a JOIN tna.employee e ON e.tenant_id=a.tenant_id AND e.id=a.employee_id
            WHERE a.tenant_id=#{tenantId} AND a.id=#{accountId}
            """)
    int publish(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId,
            @Param("monthStart") LocalDate monthStart, @Param("closureVersion") long closureVersion,
            @Param("accountId") UUID accountId);

    @Insert("""
            INSERT INTO tna.payroll_handoff_exit(tenant_id,handoff_id,employee_id,settlement_id,left_on)
            SELECT e.tenant_id,#{handoffId},e.id,s.id,e.left_on
            FROM tna.employee e JOIN tna.leave_exit_settlement s
                 ON s.tenant_id=e.tenant_id AND s.employee_id=e.id AND s.left_on=e.left_on
            WHERE e.tenant_id=#{tenantId} AND e.left_on>=#{monthStart} AND e.left_on<#{followingMonth}
            """)
    int captureExitReferences(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId,
            @Param("monthStart") LocalDate monthStart, @Param("followingMonth") LocalDate followingMonth);

    @Select("""
            SELECT handoff_id FROM tna.payroll_handoff_ack WHERE tenant_id=#{tenantId} AND handoff_id=#{handoffId}
            """)
    UUID acknowledgedId(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId);

    @Insert("""
            INSERT INTO tna.payroll_handoff_ack(tenant_id,handoff_id,received_by,receiver_name)
            SELECT a.tenant_id,#{handoffId},a.id,e.display_name
            FROM tna.tenant_account a JOIN tna.employee e ON e.tenant_id=a.tenant_id AND e.id=a.employee_id
            WHERE a.tenant_id=#{tenantId} AND a.id=#{accountId}
            """)
    int acknowledge(@Param("tenantId") UUID tenantId, @Param("handoffId") UUID handoffId, @Param("accountId") UUID accountId);
}
