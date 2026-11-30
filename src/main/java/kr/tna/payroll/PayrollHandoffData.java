package kr.tna.payroll;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.worktime.MonthCloseExportMapper.Row;

final class PayrollHandoffData {
    private PayrollHandoffData() { }

    enum Status {
        WAITING, RECEIVED, STALE, SUPERSEDED;

        boolean current() { return this == WAITING || this == RECEIVED; }
    }

    record Blocker(String code, String message, String employeeNo, String employeeName) { }
    record Receipt(UUID receivedBy, String receiverName, Instant receivedAt, long revision) { }
    record Summary(UUID id, String month, long revision, UUID closureId, long closureVersion, Instant closedAt,
            UUID publishedBy, String publisherName, Instant publishedAt, long employeeCount, long exitCount,
            Status status, Receipt receipt) { }
    record Preview(String month, String companyName, UUID closureId, Long closureVersion, Instant closedAt,
            long exitExpected, long exitReady, List<Blocker> blockers, String previewToken, List<Summary> history) { }
    record Inbox(String month, Status status, int page, boolean hasNext, List<Summary> rows) { }
    record Detail(String companyName, Summary handoff, boolean canAcknowledge, List<Attendance> attendance, List<Exit> exits) { }
    record PublishForm(String month, Long closureVersion, String previewToken, UUID commandId) { }
    record Published(UUID id, String month, long revision, UUID closureId, long closureVersion) { }
    record AckForm(Long expectedRevision, UUID commandId) { }
    record File(String name, byte[] bytes) { }

    record Attendance(UUID employeeId, String employeeNo, String employeeName, String organizationCode, String organizationName,
            int employedDays, Integer workedDays, Long actualMillis, double leaveDays, Long paidLeaveMillis,
            Long approvedOvertimeMillis, Long unapprovedExtraMillis, Long nightWorkMillis, Long holidayWorkMillis,
            Integer lateCount, Long lateMillis, Integer earlyLeaveCount, Long earlyLeaveMillis, BigDecimal absenceDays) {
        static Attendance from(Row row) {
            return new Attendance(row.employeeId(), row.employeeNo(), row.employeeName(), row.organizationCode(),
                    row.organizationId() == null ? "소속 미등록" : row.organizationName(), row.employedDays(),
                    row.workedDays(), row.actualMillis(), row.leaveDays(), row.paidLeaveMillis(), row.approvedOvertimeMillis(),
                    row.unapprovedExtraMillis(), row.nightWorkMillis(), row.holidayWorkMillis(), row.lateCount(),
                    row.lateMillis(), row.earlyLeaveCount(), row.earlyLeaveMillis(), row.absenceDays());
        }
    }
    record Exit(UUID employeeId, String employeeNo, String employeeName, LocalDate leftOn, UUID settlementId,
            Instant settledAt, BigDecimal settlementDays, List<Bucket> buckets) { }
    record Bucket(Integer entitlementYear, LocalDate usableFrom, LocalDate usableTo, BigDecimal openingDays,
            BigDecimal grantDays, BigDecimal carryDays, BigDecimal usedDays, BigDecimal restoredDays,
            BigDecimal adjustmentDays, BigDecimal expireDays, BigDecimal balanceDays, BigDecimal settlementDays) { }
}
