package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V48 사외 근무 스키마(설계 2026-11-27-outside-work-design.md §6). */
class OutsideWorkSchemaIT {
    JdbcTemplate db;
    UUID tenant, employee, account;

    @BeforeEach void seed() {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        tenant = UUID.randomUUID(); employee = UUID.randomUUID(); account = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 사외 근무')", tenant, "OUTSIDE-" + tenant);
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,'W1','합성 사원',DATE '2026-01-01')", tenant, employee);
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,'synthetic')", tenant, account, employee, account + "@example.test");
    }

    /** 결재선·근태 유형 FK는 이 시험과 무관하므로 이 연결에서만 건너뛰고 검사 조건과 유일 색인만 본다. */
    private int request(UUID id, String kind, String outsideKind, String from, String to, UUID original) {
        var isolated = new JdbcTemplate(DatabaseFixture.start().unpooledAdminDataSource());
        return isolated.execute((java.sql.Connection c) -> {
            try (var st = c.createStatement()) { st.execute("SET session_replication_role = replica"); }
            try (var ps = c.prepareStatement("""
                    INSERT INTO tna.approval_request(tenant_id,id,target_employee_id,author_account_id,kind,status,current_approver_id,
                        approver_assignment_id,approver_assignment_version,reason,from_date,to_date,client_command_id,form_version_id,
                        original_request_id,outside_work_kind)
                    VALUES (?,?,?,?,?,'PENDING',gen_random_uuid(),gen_random_uuid(),0,'합성',CAST(? AS date),CAST(? AS date),
                        gen_random_uuid(),gen_random_uuid(),?,?)""")) {
                ps.setObject(1, tenant); ps.setObject(2, id); ps.setObject(3, employee); ps.setObject(4, account);
                ps.setString(5, kind); ps.setString(6, from); ps.setString(7, to);
                ps.setObject(8, original, Types.OTHER); ps.setString(9, outsideKind);
                return ps.executeUpdate();
            }
        });
    }

    private int event(String source, UUID network, UUID request) {
        return db.update("""
                INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,client_command_id,
                    source,validated_ip,network_id,outside_request_id,assigned_work_date)
                VALUES (?,?,?,'IN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,CAST('198.51.100.7' AS inet),?,?,CURRENT_DATE)""",
                tenant, UUID.randomUUID(), employee, UUID.randomUUID(), source, network, request);
    }

    @Test void newCompaniesGetTheOutsideWorkForms() {
        assertEquals(List.of("E01:OUTSIDE_WORK:사외 근무 신청서", "E02:CANCEL_OUTSIDE_WORK:사외 근무 취소 신청서"), db.queryForList("""
                SELECT f.code||':'||f.kind||':'||v.name FROM tna.request_form f
                JOIN tna.request_form_version v ON v.tenant_id=f.tenant_id AND v.form_id=f.id
                WHERE f.tenant_id=? AND f.kind IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK') AND v.enabled AND v.revision=1
                ORDER BY f.code""", String.class, tenant));
    }

    @Test void outsideWorkKindAndPeriodFollowTheRequestKind() {
        assertEquals(1, request(UUID.randomUUID(), "OUTSIDE_WORK", "BUSINESS_TRIP", "2026-12-01", "2026-12-31", null));
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "OUTSIDE_WORK", null, "2026-12-01", "2026-12-01", null));
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "OUTSIDE_WORK", "TRAVEL", "2026-12-01", "2026-12-01", null));
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "OUTSIDE_WORK", "FIELD", "2026-12-01", "2027-01-01", null));
        UUID original = UUID.randomUUID();
        assertEquals(1, request(original, "OUTSIDE_WORK", "REMOTE", "2026-12-01", "2026-12-02", null));
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "CANCEL_OUTSIDE_WORK", "REMOTE", "2026-12-01", "2026-12-02", original));
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "CANCEL_OUTSIDE_WORK", null, "2026-12-01", "2026-12-02", null));
        assertEquals(1, request(UUID.randomUUID(), "CANCEL_OUTSIDE_WORK", null, "2026-12-01", "2026-12-02", original));
        // 같은 원신청의 대기 취소는 하나뿐이다.
        assertThrows(DataIntegrityViolationException.class, () -> request(UUID.randomUUID(), "CANCEL_OUTSIDE_WORK", null, "2026-12-01", "2026-12-02", original));
        assertEquals(Boolean.TRUE, db.queryForObject("""
                SELECT has_column_privilege('tna_app','tna.approval_request','outside_work_kind','INSERT')
                   AND has_column_privilege('tna_app','tna.approval_request','outside_work_kind','SELECT')
                   AND has_column_privilege('tna_app','tna.attendance_event','outside_request_id','INSERT')
                   AND has_column_privilege('tna_app','tna.attendance_event','outside_request_id','SELECT')
                   AND NOT has_column_privilege('tna_app','tna.attendance_event','validated_ip','SELECT')""", Boolean.class));
    }

    @Test void onlyNetworkEventsNeedANetworkAndOutsideEventsNeedTheirOwnRequest() {
        UUID network = UUID.randomUUID(), outside = UUID.randomUUID();
        db.update("INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,reason,created_by) VALUES (?,?,CAST('127.0.0.1/32' AS cidr),'합성 허용망',CURRENT_TIMESTAMP,'합성',?)",
                tenant, network, account);
        assertEquals(1, request(outside, "OUTSIDE_WORK", "FIELD", "2026-12-01", "2026-12-01", null));
        assertEquals(1, event("IP", network, null));
        assertEquals(1, event("OUTSIDE", null, outside));
        assertThrows(DataIntegrityViolationException.class, () -> event("IP", null, null));
        assertThrows(DataIntegrityViolationException.class, () -> event("OUTSIDE", network, outside));
        assertThrows(DataIntegrityViolationException.class, () -> event("OUTSIDE", null, null));
        assertThrows(DataIntegrityViolationException.class, () -> event("OUTSIDE", null, UUID.randomUUID()));
        assertThrows(DataIntegrityViolationException.class, () -> event("VPN", network, null));
    }

    @Test void calc4IsAnAllowedRuleVersion() {
        UUID run = UUID.randomUUID();
        assertEquals(1, db.update("INSERT INTO tna.calculation_run(tenant_id,id,employee_id,requested_by,from_date,to_date,expanded_from,expanded_to,engine_version) VALUES (?,?,?,NULL,DATE '2026-12-01',DATE '2026-12-01',DATE '2026-12-01',DATE '2026-12-01','CALC-4')",
                tenant, run, employee));
        assertEquals(1, db.update("""
                INSERT INTO tna.day_result(tenant_id,id,run_id,employee_id,work_date,result_revision,input_revision,review_revision,
                  source_fingerprint,rule_version,status,leave_days,reason_codes,input_refs)
                VALUES (?,?,?,?,DATE '2026-12-01',1,1,0,?,'CALC-4','CALCULATED',0,'[]'::jsonb,'[]'::jsonb)""",
                tenant, UUID.randomUUID(), run, employee, "d".repeat(64)));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("INSERT INTO tna.calculation_run(tenant_id,id,employee_id,requested_by,from_date,to_date,expanded_from,expanded_to,engine_version) VALUES (?,?,?,NULL,DATE '2026-12-01',DATE '2026-12-01',DATE '2026-12-01',DATE '2026-12-01','CALC-5')",
                tenant, UUID.randomUUID(), employee));
    }
}
