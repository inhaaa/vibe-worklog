package kr.tna.payroll;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.tna.payroll.PayrollHandoffData.Detail;
import kr.tna.worktime.ReviewWorkbook;
import kr.tna.worktime.ReviewWorkbook.Sheet;

final class PayrollHandoffWorkbook {
    private static final DateTimeFormatter SEOUL = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Seoul"));

    private PayrollHandoffWorkbook() { }

    static byte[] write(Detail detail) {
        var summary = detail.handoff();
        var info = List.of(List.<Object>of("회사", detail.companyName()), List.<Object>of("대상 월", summary.month()),
                List.<Object>of("인계 버전", summary.revision()), List.<Object>of("월 마감 버전", summary.closureVersion()),
                List.<Object>of("마감 시각(서울)", SEOUL.format(summary.closedAt())),
                List.<Object>of("발행자", summary.publisherName()),
                List.<Object>of("발행 시각(서울)", SEOUL.format(summary.publishedAt())),
                List.<Object>of("근태 사원(명)", summary.employeeCount()), List.<Object>of("퇴사자(명)", summary.exitCount()));

        var attendance = new ArrayList<List<Object>>();
        attendance.add(List.of("사번", "성명", "부서코드", "부서명", "재직일수(일)", "실근로 발생 일수(일)",
                "실근로시간(시간)", "사용 휴가(일)", "유급휴가 인정시간(시간)", "인정 연장(시간)",
                "승인 없는 초과(시간, 검토)", "야간근로(시간)", "휴일근로(시간)", "지각(회)", "지각(분)",
                "조퇴(회)", "조퇴(분)", "결근(일)"));
        for (var row : detail.attendance()) {
            attendance.add(Arrays.asList(row.employeeNo(), row.employeeName(), text(row.organizationCode()), row.organizationName(),
                    row.employedDays(), row.workedDays(), hours(row.actualMillis()), row.leaveDays(), hours(row.paidLeaveMillis()),
                    hours(row.approvedOvertimeMillis()), hours(row.unapprovedExtraMillis()), hours(row.nightWorkMillis()),
                    hours(row.holidayWorkMillis()), row.lateCount(), minutes(row.lateMillis()), row.earlyLeaveCount(),
                    minutes(row.earlyLeaveMillis()), row.absenceDays()));
        }

        var exits = new ArrayList<List<Object>>();
        exits.add(List.of("사번", "성명", "마지막 재직일", "영수증 번호", "정산 확정 시각(서울)", "정산일수(일)"));
        for (var row : detail.exits()) {
            exits.add(List.of(row.employeeNo(), row.employeeName(), row.leftOn().toString(),
                    row.settlementId().toString(), SEOUL.format(row.settledAt()), row.settlementDays()));
        }
        if (detail.exits().stream().anyMatch(exit -> !exit.buckets().isEmpty())) {
            exits.add(List.of());
            exits.add(List.of("사번", "영수증 번호", "귀속 연도", "사용 가능 시작일", "사용 가능 종료일",
                    "기초(일)", "부여(일)", "이월(일)", "사용(일)", "복원(일)", "조정(일)", "만료(일)",
                    "잔여(일)", "묶음 정산(일)"));
            for (var row : detail.exits()) {
                for (var bucket : row.buckets()) {
                    exits.add(Arrays.asList(row.employeeNo(), row.settlementId().toString(),
                            bucket.entitlementYear() == null ? "" : bucket.entitlementYear(),
                            text(bucket.usableFrom()), text(bucket.usableTo()), bucket.openingDays(), bucket.grantDays(),
                            bucket.carryDays(), bucket.usedDays(), bucket.restoredDays(), bucket.adjustmentDays(),
                            bucket.expireDays(), bucket.balanceDays(), bucket.settlementDays()));
                }
            }
        }
        return ReviewWorkbook.createSheets(List.of(new Sheet("인계 정보", info), new Sheet("월 마감 근태", attendance),
                new Sheet("퇴사 정산", exits)));
    }

    private static String text(Object value) { return value == null ? "" : value.toString(); }
    private static Double hours(Long millis) { return millis == null ? null : millis / 3_600_000.0; }
    private static Long minutes(Long millis) { return millis == null ? null : millis / 60_000; }
}
