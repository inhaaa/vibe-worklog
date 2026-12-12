package kr.tna.payroll;

import static kr.tna.payroll.PayrollHandoffData.*;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgCommands.Change;
import kr.tna.org.OrgException;
import kr.tna.request.LeaveExitData;
import kr.tna.worktime.AttendanceMonthCloseService;
import kr.tna.worktime.MonthCloseExportMapper;
import kr.tna.worktime.MonthCloseExportMapper.Event;
import kr.tna.worktime.MonthCloseExportMapper.Row;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service
final class PayrollHandoffService {
    private static final String ADMIN = "ATTENDANCE_ADMIN";
    private static final String REVIEWER = "PAYROLL_REVIEWER";
    private static final String TARGET = "PAYROLL_HANDOFF";
    private static final String PUBLISH = "PAYROLL_HANDOFF_PUBLISH";
    private static final String ACK = "PAYROLL_HANDOFF_ACK";
    private static final String EXPORT = "PAYROLL_HANDOFF_EXPORT";
    private static final int PAGE_SIZE = 50;

    private final BusinessCommands commands;
    private final OrgCommands administration;
    private final LocalDemoLogin demo;
    private final PayrollHandoffMapper mapper;
    private final MonthCloseExportMapper closes;
    private final JsonMapper json;

    PayrollHandoffService(BusinessCommands commands, OrgCommands administration, LocalDemoLogin demo,
            PayrollHandoffMapper mapper, MonthCloseExportMapper closes, JsonMapper json) {
        this.commands = commands;
        this.administration = administration;
        this.demo = demo;
        this.mapper = mapper;
        this.closes = closes;
        this.json = json;
    }

    private YearMonth selectedMonth(String rawMonth) {
        return rawMonth == null ? YearMonth.from(administration.today()).minusMonths(1) : AttendanceMonthCloseService.month(rawMonth);
    }

    Preview preview(TnaPrincipal actor, String rawMonth) {
        return read(actor, ADMIN, () -> {
            var month = selectedMonth(rawMonth);
            var prepared = prepare(actor, month);
            var event = prepared.event();
            var history = summaries(actor.tenantId(), month.atDay(1), null, PAGE_SIZE, 0);
            var blockers = new ArrayList<>(prepared.blockers());
            if (event != null && history.stream().anyMatch(item -> item.closureVersion() == event.version())) {
                blockers.add(blocker("ALREADY_PUBLISHED", "이 마감 버전의 인계가 이미 발행되었습니다."));
            }
            return new Preview(month.toString(), mapper.companyName(actor.tenantId()), event == null ? null : event.id(),
                    event == null ? null : event.version(), event == null ? null : event.changedAt(), prepared.exitExpected(),
                    prepared.exitReady(), List.copyOf(blockers), blockers.isEmpty() ? prepared.previewToken() : null, history);
        });
    }

    Published publish(TnaPrincipal actor, PublishForm form) {
        requireEnabled();
        if (form == null || form.closureVersion() == null || form.closureVersion() <= 0
                || form.previewToken() == null || !form.previewToken().matches("[a-f0-9]{64}")) {
            throw OrgException.invalid("급여 인계 준비 상태를 먼저 확인해 주세요.");
        }
        var month = AttendanceMonthCloseService.month(form.month());
        var first = month.atDay(1);
        var following = month.plusMonths(1).atDay(1);
        long version = form.closureVersion();
        String hash = OrgCommands.fingerprint(PUBLISH, month, version, form.previewToken());
        UUID id = commands.executeChecked(actor, form.commandId(), PUBLISH, TARGET, hash, "급여 인계 발행", ADMIN,
                () -> requirePrepared(actor, month, version, form.previewToken()), () -> null, () -> {
            UUID tenant = actor.tenantId();
            if (mapper.publishedId(tenant, first, version) != null)
                throw OrgException.conflict("이 마감 버전의 인계가 이미 발행되었습니다.");
            UUID handoffId = UUID.randomUUID();
            if (mapper.publish(tenant, handoffId, first, version, actor.accountId()) != 1) throw changed();
            if (mapper.captureExitReferences(tenant, handoffId, first, following) !=
                    mapper.exitCandidates(tenant, first, following).size()) throw changed();
            signedExits(tenant, handoffId);
            return audited(find(tenant, handoffId));
        });
        return read(actor, ADMIN, () -> {
            var handoff = find(actor.tenantId(), id);
            return new Published(id, handoff.month(), handoff.revision(), handoff.closureId(), handoff.closureVersion());
        });
    }

    Inbox inbox(TnaPrincipal actor, String rawMonth, String rawStatus, int page) {
        return read(actor, REVIEWER, () -> {
            if (page < 0 || page > 100_000) throw OrgException.invalid("조회 페이지를 확인해 주세요.");
            var month = rawMonth != null && rawMonth.isBlank() ? null : selectedMonth(rawMonth);
            Status status = parseStatus(rawStatus);
            var rows = summaries(actor.tenantId(), month == null ? null : month.atDay(1), status, PAGE_SIZE + 1, page * PAGE_SIZE);
            return new Inbox(month == null ? null : month.toString(), status, page, rows.size() > PAGE_SIZE,
                    List.copyOf(rows.subList(0, Math.min(rows.size(), PAGE_SIZE))));
        });
    }

    Detail detail(TnaPrincipal actor, UUID id) {
        return read(actor, REVIEWER, () -> detailLocked(actor, find(actor.tenantId(), id)));
    }

    Receipt acknowledge(TnaPrincipal actor, UUID id, AckForm form) {
        requireEnabled();
        if (form == null || form.expectedRevision() == null || form.expectedRevision() <= 0)
            throw OrgException.invalid("인계 버전을 확인해 주세요.");
        long revision = form.expectedRevision();
        String hash = OrgCommands.fingerprint(ACK, id, revision);
        commands.executeChecked(actor, form.commandId(), ACK, TARGET, hash, "급여 인계 수신 확인", REVIEWER,
                () -> {
                    var handoff = requireCurrent(actor, id, revision);
                    if (handoff.publishedBy().equals(actor.accountId())) throw OrgException.forbidden();
                }, () -> mapper.acknowledgedId(actor.tenantId(), id), () -> {
                    if (mapper.acknowledge(actor.tenantId(), id, actor.accountId()) != 1) throw changed();
                    return audited(find(actor.tenantId(), id));
                });
        return read(actor, REVIEWER, () -> requireCurrent(actor, id, revision).receipt());
    }

    File workbook(TnaPrincipal actor, UUID id) {
        var detail = read(actor, REVIEWER, () -> {
            var handoff = find(actor.tenantId(), id);
            if (!handoff.status().current()) throw changed();
            return detailLocked(actor, handoff);
        });
        var handoff = detail.handoff();
        var file = PayrollHandoffWorkbook.write(detail);
        commands.executeChecked(actor, UUID.randomUUID(), EXPORT, TARGET,
                OrgCommands.fingerprint(EXPORT, id, handoff.revision()), "급여 인계 Excel 다운로드", REVIEWER,
                () -> requireCurrent(actor, id, handoff.revision()), () -> null,
                () -> audited(find(actor.tenantId(), id)));
        return new File("worklog-payroll-" + handoff.month() + "-v" + handoff.revision() + ".xlsx", file);
    }

    private Prepared prepare(TnaPrincipal actor, YearMonth month) {
        UUID tenant = actor.tenantId();
        LocalDate first = month.atDay(1);
        var event = closes.latest(tenant, first);
        var blockers = new ArrayList<Blocker>();
        var rows = List.<Row>of();
        boolean closed = event != null && "CLOSED".equals(event.status());
        if (!closed) {
            blockers.add(blocker("MONTH_NOT_CLOSED", "회사 전체의 월 마감을 먼저 확정해 주세요."));
        } else {
            rows = closes.rows(tenant, event.id(), true, null);
            if (!event.capturedAtClose() || !event.includesPaidLeave() || rows.isEmpty()) {
                blockers.add(blocker("MONTH_DATA_MISSING", "필수 근태 항목이 저장된 마감본을 준비해 주세요."));
            }
            rows.stream().filter(PayrollHandoffService::missingPayroll).map(row ->
                    new Blocker("ATTENDANCE_UNCONFIRMED", "확정되지 않은 급여용 근태 수량을 확인해 주세요.",
                            row.employeeNo(), row.employeeName())).distinct().forEach(blockers::add);
        }
        var employees = rows.stream().map(Row::employeeId).collect(Collectors.toSet());
        var exits = mapper.exitCandidates(tenant, first, month.plusMonths(1).atDay(1));
        long ready = 0;
        for (var exit : exits) {
            if (exit.settlementId() == null) {
                blockers.add(new Blocker("EXIT_UNSETTLED", "퇴사 연차 정산을 확정해 주세요.",
                        exit.employeeNo(), exit.employeeName()));
            } else if (!exit.leftOn().equals(exit.settledLeftOn())) {
                blockers.add(new Blocker("EXIT_DATE_MISMATCH", "마지막 재직일과 확정 영수증의 일자를 확인해 주세요.",
                        exit.employeeNo(), exit.employeeName()));
            } else if (closed && !employees.contains(exit.employeeId())) {
                blockers.add(new Blocker("EXIT_EMPLOYEE_MISMATCH", "마감본에 포함된 퇴사 사원을 확인해 주세요.",
                        exit.employeeNo(), exit.employeeName()));
            } else {
                ready++;
            }
        }
        String token = blockers.isEmpty() ? OrgCommands.fingerprint(tenant, actor.accountId(), month, event.id(),
                event.version(), exits.stream().map(exit -> List.of(exit.employeeId(), exit.leftOn(), exit.settlementId())).toList()) : null;
        return new Prepared(closed ? event : null, exits.size(), ready, List.copyOf(blockers), token);
    }

    private void requirePrepared(TnaPrincipal actor, YearMonth month, long version, String previewToken) {
        var current = prepare(actor, month);
        if (current.event() == null || current.event().version() != version || !previewToken.equals(current.previewToken()))
            throw OrgException.conflict("마감 또는 퇴사 정산 자료가 바뀌었습니다. 준비 상태를 다시 확인해 주세요.");
    }

    private static boolean missingPayroll(Row row) {
        return !row.payrollCaptured() || row.workedDays() == null || row.actualMillis() == null || row.paidLeaveMillis() == null
                || row.approvedOvertimeMillis() == null || row.nightWorkMillis() == null || row.holidayWorkMillis() == null
                || row.lateCount() == null || row.lateMillis() == null || row.earlyLeaveCount() == null
                || row.earlyLeaveMillis() == null || row.absenceDays() == null;
    }

    private Detail detailLocked(TnaPrincipal actor, Summary handoff) {
        UUID tenant = actor.tenantId();
        String company = mapper.companyName(tenant);
        if (!handoff.status().current()) return new Detail(company, handoff, false, List.of(), List.of());
        var attendance = closes.rows(tenant, handoff.closureId(), true, null).stream().map(Attendance::from).toList();
        boolean canAck = handoff.status() == Status.WAITING && !handoff.publishedBy().equals(actor.accountId());
        return new Detail(company, handoff, canAck, attendance, signedExits(tenant, handoff.id()));
    }

    private List<Exit> signedExits(UUID tenant, UUID id) {
        return mapper.storedExits(tenant, id).stream().map(this::exit).toList();
    }

    private Exit exit(PayrollHandoffMapper.StoredExit row) {
        try {
            var settlement = json.readValue(row.snapshot(), LeaveExitData.Preview.class);
            if (settlement == null || !row.employeeId().equals(settlement.employeeId()) || !row.leftOn().equals(settlement.leftOn())
                    || !row.settlementId().equals(settlement.settlementId()) || settlement.rows() == null
                    || settlement.employeeNo() == null || settlement.employeeName() == null || settlement.settlementDays() == null
                    || row.settlementDays().compareTo(settlement.settlementDays()) != 0) throw invalidSettlement();
            var buckets = settlement.rows().stream().map(item -> new Bucket(item.entitlementYear(), item.usableFrom(), item.usableTo(),
                    item.openingDays(), item.grantDays(), item.carryDays(), item.usedDays(), item.restoredDays(),
                    item.adjustmentDays(), item.expireDays(), item.balanceDays(), item.settlementDays())).toList();
            return new Exit(row.employeeId(), settlement.employeeNo(), settlement.employeeName(), row.leftOn(), row.settlementId(),
                    row.settledAt(), row.settlementDays(), buckets);
        } catch (JacksonException error) {
            throw invalidSettlement();
        }
    }

    private Summary requireCurrent(TnaPrincipal actor, UUID id, long revision) {
        var handoff = find(actor.tenantId(), id);
        if (!handoff.status().current() || handoff.revision() != revision) throw changed();
        return handoff;
    }

    private Summary find(UUID tenant, UUID id) {
        var row = mapper.find(tenant, id);
        if (row == null) throw OrgException.notFound();
        return row.summary();
    }

    private List<Summary> summaries(UUID tenant, LocalDate month, Status status, int limit, int offset) {
        return mapper.list(tenant, month, status == null ? null : status.name(), limit, offset).stream()
                .map(PayrollHandoffMapper.SummaryRow::summary).toList();
    }

    private static Change audited(Summary summary) {
        return new Change(summary.id(), null, Map.of("month", summary.month(), "handoffId", summary.id(),
                "revision", summary.revision(), "closureId", summary.closureId(), "closureVersion", summary.closureVersion(),
                "status", summary.status().name()));
    }

    private <T> T read(TnaPrincipal actor, String role, Supplier<T> operation) {
        requireEnabled();
        return commands.readShared(actor, role, operation);
    }

    private void requireEnabled() {
        if (demo.publicDemo()) throw OrgException.forbidden();
    }

    private static Status parseStatus(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Status.valueOf(value);
        } catch (IllegalArgumentException error) {
            throw OrgException.invalid("조회할 인계 상태를 확인해 주세요.");
        }
    }

    private static Blocker blocker(String code, String message) {
        return new Blocker(code, message, null, null);
    }

    private static OrgException changed() {
        return OrgException.conflict("인계 또는 마감 상태가 바뀌었습니다. 최신 인계를 다시 확인해 주세요.");
    }

    private static OrgException invalidSettlement() {
        return OrgException.conflict("확정 영수증의 사원과 정산 내용을 확인해 주세요.");
    }

    private record Prepared(Event event, long exitExpected, long exitReady, List<Blocker> blockers, String previewToken) { }
}
