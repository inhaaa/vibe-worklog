# 사외 근무(외근·출장·재택) (F 묶음) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 직원이 외근·출장·재택을 '사외 근무 신청'(E01)으로 미리 내고, 최종 승인된 날에는 허용망 밖에서도 출퇴근을 기록한다. 그 기록에는 '사외'와 근거 신청이 남는다. 출장일은 출퇴근 기록이 없어도 소정근로를 실제 근로로 인정한다(CALC-4). 외근·재택은 지금처럼 기록으로 계산한다. 취소(E02)가 최종 승인되면 그 뒤로는 사외 출퇴근이 닫히고 그 기간을 다시 계산한다.

**Architecture:** 신청은 새 테이블 없이 `approval_request`에 종류 `OUTSIDE_WORK`·`CANCEL_OUTSIDE_WORK`와 열 `outside_work_kind`를 더해 기존 `LeaveWorkflowService`의 제출·결재·철회·반려·결재자 변경·취소 경로와 `request_effect`, 신청서별 결재선(`FormRouteResolver`), 알림(`NotificationRules`)을 그대로 쓴다. 최종 승인과 취소 승인은 연장근무처럼 그 기간을 `reviseDay`로 표시하고, 컨트롤러의 `recalculateAfterDecision`이 오늘까지 다시 계산한다. 출퇴근은 `ClockService.record`가 허용망을 못 찾으면 `ClockMapper.outsideWork`(그날 효력 있는 승인 사외 근무)를 찾아 출처 `OUTSIDE`로 저장한다. 계산은 `WorktimeService.input`이 같은 조회로 출장 여부를 `DayInput.businessTrip`에 싣고, `WorktimeCalculator`가 출장 근무일의 인정 구간을 '확인된 출퇴근 하나'로 바꿔 기존 계산식을 그대로 통과시킨다.

**Tech Stack:** Spring Boot 4.1 / Java 25, MyBatis annotation mapper, PostgreSQL 18 + Flyway, React 19 + Vitest, JUnit 5 + 외부 테스트 DB(`DatabaseFixture`).

설계: [docs/superpowers/specs/2026-11-27-outside-work-design.md](../specs/2026-11-27-outside-work-design.md)

---

## 공통 실행 방법

- 작업 디렉터리: `C:\Users\ihpark\dev\vibe-attendance\target\claude-opening-prep-20261123` (브랜치 `claude/opening-prep-20261123`). 브랜치를 바꾸지 않는다. Push 금지. bare `git stash` 금지.
- Maven은 **Bash 도구에서** 스크립트로 실행한다(PowerShell 도구는 `-D` 인자를 망가뜨린다). 한 번에 하나만 실행한다.
  - 단위: `powershell -NoProfile -File "C:\Users\ihpark\AppData\Local\Temp\claude\c6d09512e35b8bb6\ff996283-e18f-4a51-b946-d1e31871cf61\scratchpad\mvn-test.ps1" -q test -Dfrontend.skip=true -Dspring-boot.repackage.skip=true -Dtest=A,B`
  - 통합: `... mvn-test.ps1 -q verify -Dfrontend.skip=true -Dspring-boot.repackage.skip=true -Dit.test=A,B -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
  - `-q`가 아무것도 출력하지 않으면 `target/failsafe-reports`·`target/surefire-reports`에서 이번에 돌린 클래스만 읽는다(예전 보고서가 남아 있다).
- 프런트엔드: `cd frontend; npx vitest run <파일>`; 빌드 `npm run build`.
- 커밋 메시지 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- 회사 격리·RLS·권한을 약화하지 않는다. 새 테이블은 없고, 새 열은 기존 테이블 단위 `GRANT SELECT, INSERT`(V5·V6)를 그대로 받는다. 본인 결재 금지(`independent`, `approval_request_approver_not_target`)와 결재자 자격 검사는 그대로 둔다.
- 사외 기록에 위치 정보는 남기지 않는다. 접속 IP(`validated_ip`)는 허용망 기록이 이미 남기는 값과 같다. 감사(`org_audit_event`)에 IP를 넣지 않는 기존 동작도 그대로다.
- 사용자에게 보이는 문구는 한국어다. 기존 도우미(`BusinessCommands.execute/read`, `OrgCommands.fingerprint/requiredText/checkVersion`, `FormRouteResolver`, `reviseDay`)와 기존 코드 모양(촘촘한 한 줄 SQL, record)을 따른다. 설정값·인터페이스·추상화를 새로 만들지 않는다.

## 설계와 코드를 대조해 정한 점

설계가 정하지 않았거나 코드와 맞지 않는 곳은 가장 작은 쪽으로 정했다. 구현 중 바꾸지 않는다.

1. **사원 단위 잠금**: 따로 만들지 않는다. 모든 신청 명령은 `BusinessCommands.execute`가 회사 단위 `pg_advisory_xact_lock`을 잡은 뒤 실행하므로, 같은 사원의 동시 제출도 겹침 검사가 직렬로 돈다(사원 단위보다 넓은 잠금).
2. **회사가 E01·E02를 이미 쓰는 경우**: V25(연장 `OT1`, `OT2`…)와 같이 `OW1`, `OW2`…를 쓴다. 설계의 "다음 번호"는 이 방식으로 해석한다.
3. **허용망 출처 이름**: 기존 값 `IP`를 '허용망 출처'로 그대로 쓴다. 새 값은 `OUTSIDE`뿐이다. `network_id`는 `IP`일 때만, `outside_request_id`는 `OUTSIDE`일 때만 채운다(검사 조건). 근거 신청 FK는 `(tenant_id, outside_request_id, employee_id)`→`approval_request(tenant_id, id, target_employee_id)`라 다른 사원의 신청을 가리킬 수 없다.
4. **CALC-4 표시 마이그레이션 없음**: CALC-3과 CALC-4는 승인된 출장일에서만 다르다. 출장 신청은 V48 전에 있을 수 없으므로 V46 같은 '재계산 필요' 표시는 하지 않는다. `RULE_VERSION`을 올리면 `calculateDatesAsSystem`의 '이미 현재' 판단에서 예전 결과가 빠질 뿐이다.
5. **출장 인정 대상**: 고정 근무(선택근무 아님)의 소정근로일(`WORKDAY`, 소정 > 0, 종일 휴가 아님)만이다. 선택근무 출장일은 지금 규칙대로 기록으로 계산한다. 휴일·비근무일 출장도 기록만으로 계산한다(설계 §4).
6. **출장일 반차**: 인정 구간은 소정근로 구간에서 반차 쪽을 뺀 부분이다. 나누는 기준은 지각·조퇴 판정의 반차 기준(가운데 시각 전에 시작하는 첫 휴게, 없으면 가운데 시각)과 같다. 계산기에 `expected(schedule, leavePart)`로 뽑아 둘이 함께 쓴다.
7. **출장일 기록과 합치기**: 기록이 하나만 있으면 빠진 쪽은 예정 시작·종료 시각으로 채운다. 기록 구간의 휴게는 유효한 근로 확인(출퇴근 둘 다 있고 개정이 맞음)이 있으면 그 휴게, 아니면 예정 휴게를 구간으로 자른 것이다. 인정 구간과 기록 구간의 합집합을 실근로로 본다. 계산기는 합집합의 처음~끝을 출퇴근 하나로, 그 사이 빈 곳을 확인 휴게로 바꿔 기존 계산(일정 밖·인정 연장·야간·휴게 부족)을 그대로 쓴다. 그래서 체류는 처음~끝, 확인 휴게는 그 사이 빈 시간이다. 사유 코드 `BUSINESS_TRIP_SCHEDULED_WORK`(정보용)를 남긴다. 대기 정정·중복·순서가 잘못된 기록은 지금처럼 검토로 남긴다.
8. **승인 때 다시 검사**: 휴가 신청은 사외 근무와의 겹침을 보지 않으므로(설계에 없음, 바꾸지 않음), 최종 승인 때 같은 사원의 다른 사외 근무·하루 휴가 겹침을 다시 검사한다. 승인 뒤에 하루 휴가가 승인되면 그날은 휴가가 우선한다(`approvedLeaveDays=1`이면 출장 인정 없음).
9. **취소 시점**: 설계대로 시작 전후 제한이 없다. 본인만 일반 경로로 취소를 신청하고 담당자 예외 취소(`canCancelException`)는 휴가에만 둔다. 마감된 달이 기간에 있으면 지금처럼 `requireOpen`이 거절한다.
10. **신청 화면 API**: 연장근무처럼 JSON으로 제출한다(`POST /me/outside-work/submit`). 결재선 미리보기는 이미 있는 `GET /requests/route-preview?kind=OUTSIDE_WORK`를 쓰고, 기간 검사는 제출 때만 한다(별도 미리보기 검사 없음). 결재선 토큰은 연장근무처럼 필수다.
11. **담당자 '출퇴근기록 화면'**: 담당자용 출퇴근 사건 목록 화면은 따로 없다. 담당자가 사건을 보는 곳인 '계산 근거'(`/worktime/results/{id}`, `worktime/result`)의 원천·유효 사건 표와, 같은 컴포넌트를 쓰는 직원 '출퇴근 기록'(`clock/history`)의 구분 열에 '사외(외근/출장/재택)'을 붙인다. 표시 근거는 사건 ID→종류 맵(`outsideEvents`)이다. `ClockData.Event`에는 열을 더하지 않는다(V31이 서명한 원천 지문 바이트가 바뀌기 때문).
12. **허용망 밖 거절 문구**: 서비스는 `403` "사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다."를 던진다. 홈 위젯의 403 문구도 같은 문장으로 바꾼다(기존 "허용된 네트워크에서만 …"를 대신함).
13. **신청서 목록 수**: 새 회사는 신청서가 5개에서 7개가 된다. `RequestFormManagementIT`의 기대값을 7로 바꾼다.
14. **대표 '회사 신청 현황'**: 이번 범위가 아니다. `RequestScope.OUTSIDE_WORK`를 대표 화면에 넘기면 지금 SQL 조건에 맞는 행이 없어 빈 목록이다. 메뉴도 추가하지 않는다.
15. **기간 조회·홈의 기록 상태 문구**: 출장일에 기록이 없으면 '출퇴근 기간 조회'의 기록 상태(`MISSING`)와 홈 '미출근'·'확인 필요' 문구는 지금 그대로다. 계산 결과(실근로·결근 없음)는 맞게 나온다. 남는 점으로 결과 문서에 적는다.

## 파일 구조

| 파일 | 책임 |
| --- | --- |
| `src/main/resources/db/migration/V48__outside_work.sql` (생성) | 신청·효력·신청서 종류, `outside_work_kind`, E01·E02 자동 생성, `attendance_event` 출처·근거 신청, CALC-4 |
| `src/main/java/kr/tna/request/LeaveWorkflowService.java`, `LeaveWorkflowMapper.java`, `RequestData.java`, `FormRouteResolver.java`, `RequestScope.java`, `RequestController.java` (수정) | 제출·검사·결재·취소 효력, `RequestView.outsideWorkKind`, 신청현황 범위, 상세의 취소 가능 여부 |
| `src/main/java/kr/tna/request/OutsideWorkController.java` (생성) | `/me/outside-work` 화면 자료와 JSON 제출 |
| `src/main/java/kr/tna/approval/RequestFormService.java`, `notification/NotificationText.java`, `workspace/WorkspaceQueries.java` (수정) | 신청서 종류, 알림 요약, 홈·일정 신청 문구 |
| `src/main/java/kr/tna/common/config/SecurityConfiguration.java`, `common/web/ReactPageViewResolver.java` (수정) | 경로 권한, 화면 모델 키 |
| `src/main/java/kr/tna/clock/ClockMapper.java`, `ClockService.java`, `AttendanceController.java` (수정) | 사외 출퇴근 저장·거절, 오늘 사외 근무 안내, 사외 사건 표시 |
| `src/main/java/kr/tna/worktime/WorktimeCalculator.java`, `WorktimeService.java`, `WorktimeMapper.java`, `WorktimeController.java`, `AuditSummary.java` (수정) | 출장 인정(CALC-4), 사외 사건 맵 |
| `src/test/java/kr/tna/OutsideWorkSchemaIT.java`, `OutsideWorkIT.java`, `src/test/java/kr/tna/worktime/BusinessTripTest.java` (생성) | 새 시험 |
| `src/test/java/kr/tna/MigrationRunnerIT.java`, `CodeMigrationUpgradeIT.java`, `RequestFormManagementIT.java`, `DailyAttendanceResultIT.java`, `OvertimeRecognitionIT.java`, `notification/NotificationTextTest.java`, `worktime/AuditSummaryBatchTest.java` (수정) | 바뀐 규칙에 맞춘 기존 시험 |
| `frontend/src/pages/OutsideWorkPage.tsx`, `OutsideWorkPage.test.tsx` (생성) | 사외 근무 신청 화면 |
| `frontend/src/pages/leavePart.ts`, `WorkflowTypes.ts`, `WorkflowPages.tsx`, `WorkflowPages.test.tsx`, `WorkspaceHome.tsx`, `WorkspaceHome.test.tsx`, `RequestFormPage.tsx`, `frontend/src/navigation.ts`, `navigation.test.ts`, `App.tsx` (수정) | 종류 이름, 상세·목록, 출퇴근 안내, '사외' 표시, 메뉴 |

---

### Task 1: V48 스키마 (신청 종류·사외 근무 종류·신청서·사외 출처·CALC-4)

**Files:**
- Create: `src/main/resources/db/migration/V48__outside_work.sql`
- Create: `src/test/java/kr/tna/OutsideWorkSchemaIT.java`
- Modify: `src/test/java/kr/tna/MigrationRunnerIT.java:31-36` (47 → 48)
- Modify: `src/test/java/kr/tna/CodeMigrationUpgradeIT.java` (V47→V48 업그레이드 시험 1개 추가)
- Modify: `src/test/java/kr/tna/RequestFormManagementIT.java:49` (5 → 7)

- [ ] **Step 1: 실패하는 스키마 시험**

```java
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
        return db.execute((java.sql.Connection c) -> {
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
                   AND has_column_privilege('tna_app','tna.attendance_event','outside_request_id','INSERT')""", Boolean.class));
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
```

`CodeMigrationUpgradeIT`에 기존 회사 자동 생성 시험을 `v46FlagsOnlyOpenMonthPreCalc3OvertimeDaysForRecalculation` 뒤에 더한다.

```java
    @Test void v48ProvisionsOutsideWorkFormsForExistingCompaniesAndKeepsTheirCodes() {
        var fixture = DatabaseFixture.start(); var cluster = new JdbcTemplate(fixture.adminDataSource());
        String database = "tna_v48_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String url = fixture.jdbcUrl().replace("/" + DatabaseFixture.DATABASE_NAME, "/" + database);
        var original = (DriverManagerDataSource) fixture.adminDataSource();
        var adminSource = new DriverManagerDataSource(url, original.getUsername(), original.getPassword());
        var migrationSource = new DriverManagerDataSource(url, DatabaseFixture.MIGRATION_USER, DatabaseFixture.MIGRATION_PASSWORD);
        cluster.execute("CREATE DATABASE " + database);
        try {
            var db = new JdbcTemplate(adminSource);
            cluster.execute("REVOKE ALL ON DATABASE " + database + " FROM PUBLIC");
            cluster.execute("GRANT CONNECT ON DATABASE " + database + " TO tna_migration,tna_app,tna_auth,tna_operator");
            cluster.execute("GRANT CREATE ON DATABASE " + database + " TO tna_migration");
            db.execute("GRANT USAGE,CREATE ON SCHEMA public TO tna_migration");
            assertTrue(Flyway.configure().dataSource(migrationSource).target("47").load().migrate().success);
            UUID tenant = UUID.randomUUID(), custom = UUID.randomUUID();
            db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 V48')", tenant, "V48-" + tenant);
            db.update("INSERT INTO tna.request_form(tenant_id,id,code,kind) VALUES (?,?,'E01','LEAVE_DAY')", tenant, custom);

            var upgrade = Flyway.configure().dataSource(migrationSource).target("48").load().migrate();
            assertTrue(upgrade.success); assertEquals(1, upgrade.migrationsExecuted);

            assertEquals(custom, db.queryForObject("SELECT id FROM tna.request_form WHERE tenant_id=? AND code='E01'", UUID.class, tenant));
            assertEquals(List.of("E02:CANCEL_OUTSIDE_WORK", "OW1:OUTSIDE_WORK"), db.queryForList("""
                    SELECT f.code||':'||f.kind FROM tna.request_form f JOIN tna.request_form_version v ON v.tenant_id=f.tenant_id AND v.form_id=f.id
                    WHERE f.tenant_id=? AND f.kind IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK') AND v.enabled AND v.revision=1 ORDER BY f.code""",
                    String.class, tenant));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_policies WHERE policyname='outside_work_registry_scan'", Integer.class));
        } finally { cluster.execute("DROP DATABASE " + database + " WITH (FORCE)"); }
    }
```

`MigrationRunnerIT`의 `47`과 `'47'`을 `48`, `'48'`로 바꾼다. `RequestFormManagementIT:49`의 `assertEquals(5,initial.forms().size());`를 `assertEquals(7,initial.forms().size());`로 바꾼다.

- [ ] **Step 2: 실패 확인** — `-Dit.test=OutsideWorkSchemaIT,CodeMigrationUpgradeIT,MigrationRunnerIT,RequestFormManagementIT` → `outside_work_kind` 열 없음, V48 없음, 신청서 5개로 FAIL.

- [ ] **Step 3: 마이그레이션**

```sql
-- 사외 근무(외근·출장·재택) (설계 2026-11-27-outside-work-design.md §2·§3·§6)
ALTER TABLE tna.request_form DROP CONSTRAINT request_form_kind_check,
    ADD CONSTRAINT request_form_kind_check CHECK (kind IN
        ('LEAVE_DAY','CANCEL_LEAVE','ATTENDANCE_CORRECTION','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK'));

-- 사외 근무 종류는 사외 근무 신청에만 둔다. 취소 신청은 원신청의 종류를 본다. 기간은 하루 이상 31일 이하다.
ALTER TABLE tna.approval_request DROP CONSTRAINT approval_request_kind_valid,
    ADD CONSTRAINT approval_request_kind_valid CHECK (kind IN
        ('LEAVE_DAY','CANCEL_LEAVE','ATTENDANCE_CORRECTION','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')),
    DROP CONSTRAINT request_policy_required,
    ADD CONSTRAINT request_policy_required CHECK
        ((kind IN ('OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')) = (attendance_type_version_id IS NULL)),
    ADD COLUMN outside_work_kind varchar(20),
    ADD CONSTRAINT outside_work_kind_valid CHECK ((kind='OUTSIDE_WORK') = (outside_work_kind IS NOT NULL)
        AND (outside_work_kind IS NULL OR outside_work_kind IN ('FIELD','BUSINESS_TRIP','REMOTE'))),
    ADD CONSTRAINT outside_work_request_shape CHECK (kind NOT IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK') OR
        (to_date-from_date<=30 AND NOT exceptional AND leave_bucket_id IS NULL AND form_version_id IS NOT NULL
         AND (kind='CANCEL_OUTSIDE_WORK')=(original_request_id IS NOT NULL)));

CREATE UNIQUE INDEX outside_work_cancel_pending ON tna.approval_request(tenant_id,original_request_id)
    WHERE kind='CANCEL_OUTSIDE_WORK' AND status='PENDING';

ALTER TABLE tna.request_effect DROP CONSTRAINT request_effect_kind_valid,
    ADD CONSTRAINT request_effect_kind_valid CHECK (effect_kind IN
        ('LEAVE','CORRECTION','CANCEL','OVERTIME','CANCEL_OVERTIME','OUTSIDE_WORK','CANCEL_OUTSIDE_WORK'));

-- 허용망 기록(IP)은 허용망 ID를, 사외 기록(OUTSIDE)은 같은 사원의 근거 신청을 남긴다. 접속 IP는 두 출처 모두 지금처럼 남긴다.
ALTER TABLE tna.attendance_event
    ALTER COLUMN network_id DROP NOT NULL,
    ADD COLUMN outside_request_id uuid,
    DROP CONSTRAINT attendance_event_source_valid,
    ADD CONSTRAINT attendance_event_source_valid CHECK (
        (source='IP' AND network_id IS NOT NULL AND outside_request_id IS NULL)
        OR (source='OUTSIDE' AND network_id IS NULL AND outside_request_id IS NOT NULL)),
    ADD CONSTRAINT attendance_event_outside_request FOREIGN KEY (tenant_id,outside_request_id,employee_id)
        REFERENCES tna.approval_request (tenant_id,id,target_employee_id);

-- CALC-4: 승인된 출장일의 소정근로 인정. V48 전에는 출장 신청이 없으므로 기존 결과를 재계산 대상으로 표시하지 않는다.
ALTER TABLE tna.calculation_run DROP CONSTRAINT calculation_run_engine_status_valid,
    ADD CONSTRAINT calculation_run_engine_status_valid
        CHECK (engine_version IN ('CALC-1','CALC-2','CALC-3','CALC-4') AND status IN ('RUNNING','COMPLETED','FAILED'));
ALTER TABLE tna.day_result DROP CONSTRAINT day_result_fingerprint_rule_valid,
    ADD CONSTRAINT day_result_fingerprint_rule_valid
        CHECK (source_fingerprint ~ '^[0-9a-f]{64}$' AND rule_version IN ('CALC-1','CALC-2','CALC-3','CALC-4'));

-- 회사가 이미 쓰는 코드(E01·E02 포함)는 그대로 두고 OW1, OW2…를 쓴다(V25 연장근무와 같은 방식).
CREATE FUNCTION tna.provision_outside_work_forms(company uuid) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
DECLARE previous_tenant text := current_setting('app.tenant_id',true);
        entry record; form_id uuid; candidate text; suffix integer;
BEGIN
    PERFORM set_config('app.tenant_id',company::text,true);
    FOR entry IN SELECT * FROM (VALUES ('E01','OUTSIDE_WORK','사외 근무 신청서'),
                                       ('E02','CANCEL_OUTSIDE_WORK','사외 근무 취소 신청서')) f(code,kind,name)
    LOOP
        candidate := entry.code;
        suffix := 0;
        WHILE EXISTS (SELECT 1 FROM tna.request_form WHERE tenant_id=company AND code=candidate) LOOP
            suffix := suffix+1;
            candidate := 'OW'||suffix::text;
        END LOOP;
        form_id := gen_random_uuid();
        INSERT INTO tna.request_form(tenant_id,id,code,kind) VALUES (company,form_id,candidate,entry.kind);
        INSERT INTO tna.request_form_version(tenant_id,id,form_id,revision,effective_from,enabled,name,reason)
        VALUES (company,gen_random_uuid(),form_id,1,DATE '0001-01-01',true,entry.name,'기존 결재선 적용');
    END LOOP;
    PERFORM set_config('app.tenant_id',coalesce(previous_tenant,''),true);
END $$;
REVOKE ALL ON FUNCTION tna.provision_outside_work_forms(uuid) FROM PUBLIC;
CREATE OR REPLACE FUNCTION tna.provision_request_forms() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    PERFORM tna.seed_request_forms(NEW.id);
    PERFORM tna.provision_overtime_forms(NEW.id);
    PERFORM tna.provision_outside_work_forms(NEW.id);
    RETURN NEW;
END $$;
CREATE POLICY outside_work_registry_scan ON platform.tenant_registry FOR SELECT TO tna_migration USING (true);
DO $$ DECLARE company uuid;
BEGIN
    FOR company IN SELECT id FROM platform.tenant_registry LOOP
        PERFORM tna.provision_outside_work_forms(company);
    END LOOP;
END $$;
DROP POLICY outside_work_registry_scan ON platform.tenant_registry;
```

RLS 정책과 권한은 바꾸지 않는다. 새 열은 V5·V6의 테이블 단위 `GRANT SELECT, INSERT`를 받는다.

- [ ] **Step 4: 통과 확인** — `-Dit.test=OutsideWorkSchemaIT,CodeMigrationUpgradeIT,MigrationRunnerIT,RequestFormManagementIT,DatabaseFoundationIT,OvertimeRecognitionSchemaIT` → PASS. `DatabaseFoundationIT`가 테이블별 열·권한 목록을 정확히 비교해 실패하면 그 목록에 `approval_request.outside_work_kind`, `attendance_event.outside_request_id`만 더한다.

- [ ] **Step 5: 커밋** — `feat: add outside work request kinds, forms and off-network event columns (V48)`

---

### Task 2: 사외 근무 신청·결재·취소 (기존 결재 흐름)

**Files:**
- Modify: `src/main/java/kr/tna/request/RequestData.java:56-70` (`RequestView.outsideWorkKind`)
- Modify: `src/main/java/kr/tna/request/LeaveWorkflowMapper.java` (`REQUEST_SELECT`, `SCOPE_FILTER`, `insertRequest`, `pendingCancellation`, 겹침 조회 2개)
- Modify: `src/main/java/kr/tna/request/LeaveWorkflowService.java` (제출·취소·결재·`createRequest`)
- Modify: `src/main/java/kr/tna/request/FormRouteResolver.java:31`, `src/main/java/kr/tna/approval/RequestFormService.java:15`
- Modify: `src/main/java/kr/tna/request/RequestScope.java`, `src/main/java/kr/tna/request/RequestController.java:53-57,149-162`
- Create: `src/main/java/kr/tna/request/OutsideWorkController.java`
- Modify: `src/main/java/kr/tna/common/config/SecurityConfiguration.java:91`, `src/main/java/kr/tna/common/web/ReactPageViewResolver.java:38`
- Modify: `src/main/java/kr/tna/notification/NotificationText.java:25-26`, `src/main/java/kr/tna/workspace/WorkspaceQueries.java:113-121`
- Create: `src/test/java/kr/tna/OutsideWorkIT.java`
- Modify: `src/test/java/kr/tna/notification/NotificationTextTest.java`

- [ ] **Step 1: 실패하는 통합 시험** — `OutsideWorkIT`를 만든다. Task 3·4가 같은 클래스에 시험을 더하므로 필드와 도우미를 지금 모두 둔다.

```java
package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.AccountData.ApproverForm;
import kr.tna.org.ApproverService;
import kr.tna.org.OrgException;
import kr.tna.request.LeaveWorkflowService;
import kr.tna.request.RequestData.*;
import kr.tna.worktime.WorktimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 사외 근무 신청·결재·취소, 허용망 밖 출퇴근, 출장일 재계산(설계 2026-11-27-outside-work-design.md §2·§3·§4·§7). */
@SpringBootTest
@AutoConfigureMockMvc
class OutsideWorkIT {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PAGE = "application/vnd.worklog.page+json";
    private static final String OFFICE = "127.0.0.1", OUTSIDE = "198.51.100.7";

    @Autowired MockMvc mvc;
    @Autowired LeaveWorkflowService flow;
    @Autowired ClockService clocks;
    @Autowired WorktimeService worktime;
    @Autowired ApproverService approvers;
    @Autowired Clock clock;
    private JdbcTemplate db;
    private UUID tenant;
    private LocalDate today;
    private TnaPrincipal manager, employee, approver, backup;

    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        var f = DatabaseFixture.start();
        p.add("spring.datasource.url", f::jdbcUrl);
        p.add("spring.datasource.username", () -> DatabaseFixture.APP_USER);
        p.add("spring.datasource.password", () -> DatabaseFixture.APP_PASSWORD);
        p.add("spring.datasource.hikari.maximum-pool-size", () -> 5);
        p.add("tna.auth.url", f::jdbcUrl);
        p.add("tna.auth.username", () -> DatabaseFixture.AUTH_USER);
        p.add("tna.auth.password", () -> DatabaseFixture.AUTH_PASSWORD);
    }

    @BeforeEach void company() {
        db = new JdbcTemplate(DatabaseFixture.start().adminDataSource());
        today = LocalDate.now(clock.withZone(SEOUL));
        tenant = UUID.randomUUID();
        db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 사외 근무 고객사')", tenant, "OUTSIDE-" + tenant);
        manager = member("합성 담당자", Set.of("EMPLOYEE", "ATTENDANCE_ADMIN"));
        employee = member("합성 직원", Set.of("EMPLOYEE"));
        approver = member("합성 승인자", Set.of("EMPLOYEE", "APPROVER"));
        backup = member("합성 대결자", Set.of("EMPLOYEE", "APPROVER"));
        approvers.set(manager, new ApproverForm(employee.employeeId(), approver.employeeId(), today, 0L, "합성 승인 관계", UUID.randomUUID()));
        UUID template = UUID.randomUUID(), schedule = UUID.randomUUID();
        LocalDate from = today.minusDays(14);
        db.update("INSERT INTO tna.schedule_template(tenant_id,id,code,name,created_by,updated_by) VALUES (?,?,?,'합성 고정 일정',?,?)",
                tenant, template, template.toString(), manager.accountId(), manager.accountId());
        db.update("INSERT INTO tna.schedule_version(tenant_id,id,template_id,revision,valid_from,reason,created_by) VALUES (?,?,?,1,?,'합성 버전',?)",
                tenant, schedule, template, from, manager.accountId());
        for (int day = 1; day <= 7; day++) {
            db.update("INSERT INTO tna.schedule_day(tenant_id,version_id,weekday,workday,start_time,end_time) VALUES (?,?,?,true,TIME '08:00',TIME '17:00')", tenant, schedule, day);
            db.update("INSERT INTO tna.schedule_break(tenant_id,version_id,weekday,sequence,start_time,end_time) VALUES (?,?,?,1,TIME '12:00',TIME '13:00')", tenant, schedule, day);
        }
        db.update("INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,valid_from,reason,created_by,updated_by) VALUES (?,?,?,?,?,'합성 배정',?,?)",
                tenant, UUID.randomUUID(), employee.employeeId(), schedule, from, manager.accountId(), manager.accountId());
        CalendarSeed.period(db, manager, from, today.plusDays(60), "합성 근로일 검토", "");
        db.update("INSERT INTO tna.allowed_network(tenant_id,id,network,label,valid_from,reason,created_by) VALUES (?,?,CAST('127.0.0.1/32' AS cidr),'합성 사무실',?,'합성 근거',?)",
                tenant, UUID.randomUUID(), java.sql.Timestamp.from(Instant.now().minusSeconds(86_400)), manager.accountId());
    }

    @Test void submissionRejectsPastLongAndOverlappingPeriods() {
        assertEquals("지난 날은 출퇴근 정정으로 신청해 주세요.", message(() -> submit("FIELD", today.minusDays(1), today)));
        assertEquals("사외 근무는 31일 이내로 신청해 주세요.", message(() -> submit("FIELD", today, today.plusDays(31))));
        assertEquals("외근·출장·재택 중 하나를 선택해 주세요.", message(() -> submit("TRAVEL", today, today)));
        UUID first = submit("BUSINESS_TRIP", today, today.plusDays(30));
        assertEquals("BUSINESS_TRIP", db.queryForObject("SELECT outside_work_kind FROM tna.approval_request WHERE tenant_id=? AND id=?", String.class, tenant, first));
        assertEquals(409, status(() -> submit("REMOTE", today.plusDays(30), today.plusDays(31))));
        approve(first);
        assertEquals("같은 기간에 대기 또는 승인된 사외 근무가 있습니다.", message(() -> submit("REMOTE", today.plusDays(5), today.plusDays(5))));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM tna.notification WHERE tenant_id=? AND recipient_employee_id=? AND kind='APPROVAL_REQUESTED'",
                Integer.class, tenant, approver.employeeId()));
    }

    @Test void fullDayLeaveBlocksButHalfDayLeaveAllowsOutsideWork() {
        UUID bucket = flow.openBucket(manager, new BucketForm(employee.employeeId(), today.minusDays(7), today.minusDays(7), today.plusDays(60), 5,
                "합성 기초 근거", "합성 기초", UUID.randomUUID()));
        flow.submitLeave(employee, new LeaveForm(bucket, today.plusDays(10), today.plusDays(10), null, "합성 연차", UUID.randomUUID()));
        flow.submitLeave(employee, new LeaveForm(bucket, today.plusDays(12), today.plusDays(12), null, "합성 반차", UUID.randomUUID(), "AM"));
        assertEquals("같은 기간에 대기 또는 승인된 하루 휴가가 있습니다. 반차와는 함께 신청할 수 있습니다.",
                message(() -> submit("FIELD", today.plusDays(9), today.plusDays(11))));
        assertNotNull(submit("FIELD", today.plusDays(12), today.plusDays(12)));
    }

    @Test void closedMonthIsRejected() {
        db.update("""
                INSERT INTO tna.attendance_month_closure(tenant_id,id,month_start,version,status,reason,actor_account_id,actor_name)
                VALUES (?,?,?,1,'CLOSED','합성 마감',?,'합성 담당자')""", tenant, UUID.randomUUID(), today.withDayOfMonth(1), manager.accountId());
        assertEquals(409, status(() -> submit("REMOTE", today, today)));
    }

    @Test void withdrawRejectAndReassignFollowTheExistingWorkflow() {
        UUID withdrawn = submit("FIELD", today.plusDays(1), today.plusDays(1));
        flow.withdraw(employee, withdrawn, new DecisionForm("WITHDRAW", version(withdrawn), "합성 철회", UUID.randomUUID()));
        UUID rejected = submit("FIELD", today.plusDays(1), today.plusDays(1));
        flow.reassign(manager, rejected, new ReassignForm(backup.employeeId(), version(rejected), "합성 대결", UUID.randomUUID()));
        assertEquals(403, status(() -> flow.decide(approver, rejected, new DecisionForm("REJECT", version(rejected), "이전 결재자", UUID.randomUUID()))));
        flow.decide(backup, rejected, new DecisionForm("REJECT", version(rejected), "합성 반려", UUID.randomUUID()));
        assertEquals("REJECTED", db.queryForObject("SELECT status FROM tna.approval_request WHERE tenant_id=? AND id=?", String.class, tenant, rejected));
        assertNotNull(submit("FIELD", today.plusDays(1), today.plusDays(1)));
    }

    @Test void finalApprovalAndCancellationSwitchTheEffectAndFlagTheDays() {
        UUID request = submit("BUSINESS_TRIP", today.plusDays(1), today.plusDays(3));
        approve(request);
        assertEquals("EFFECTIVE", effect(request));
        assertEquals(3, flagged(today.plusDays(1), today.plusDays(3)));
        db.update("UPDATE tna.day_input_revision SET recalculation_required=false WHERE tenant_id=? AND employee_id=?", tenant, employee.employeeId());
        UUID cancellation = cancel(request);
        assertEquals(409, status(() -> cancel(request)));
        assertEquals("EFFECTIVE", effect(request));
        approve(cancellation);
        assertEquals("CANCELED", effect(request));
        assertEquals("EFFECTIVE", effect(cancellation));
        assertEquals(3, flagged(today.plusDays(1), today.plusDays(3)));
        assertNotNull(submit("REMOTE", today.plusDays(2), today.plusDays(2)));
    }

    @Test void employeePageSubmitEndpointAdminScopeAndDetailCancelShowOutsideWork() throws Exception {
        String route = route("OUTSIDE_WORK");
        mvc.perform(post("/me/outside-work/submit").with(as(employee)).with(csrf()).contentType("application/json")
                        .content(json("FIELD", today.minusDays(1), today, route)))
                .andExpect(status().is(422)).andExpect(jsonPath("$.message").value("지난 날은 출퇴근 정정으로 신청해 주세요."));
        String body = mvc.perform(post("/me/outside-work/submit").with(as(employee)).with(csrf()).contentType("application/json")
                        .content(json("FIELD", today, today, route)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1"));
        mvc.perform(get("/me/outside-work").with(as(employee)).accept(PAGE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outsideWork.today").value(today.toString()))
                .andExpect(jsonPath("$.data.outsideWork.requests[0].id").value(id.toString()))
                .andExpect(jsonPath("$.data.outsideWork.requests[0].outsideWorkKind").value("FIELD"));
        mvc.perform(get("/admin/requests").param("scope", "OUTSIDE_WORK").with(as(manager)).accept(PAGE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("사외 근무 현황"))
                .andExpect(jsonPath("$.data.requests.length()").value(1))
                .andExpect(jsonPath("$.data.requests[0].formCode").value("E01"));
        approve(id);
        mvc.perform(get("/requests/{id}", id).with(as(employee)).accept(PAGE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canCancel").value(true))
                .andExpect(jsonPath("$.data.canCancelException").value(false))
                .andExpect(jsonPath("$.data.cancelApproval.formCode").value("E02"));
    }

    private UUID submit(String kind, LocalDate from, LocalDate to) {
        return flow.submitOutsideWork(employee, kind, from, to, "합성 사외 근무", route("OUTSIDE_WORK"), UUID.randomUUID());
    }
    private String route(String kind) { return flow.formPreview(employee, null, kind).routeToken(); }
    private void approve(UUID request) {
        flow.decide(approver, request, new DecisionForm("APPROVE", version(request), "합성 승인", UUID.randomUUID()));
    }
    private UUID cancel(UUID original) {
        return flow.requestCancellation(employee, original, new CancelForm(false, version(original), "합성 취소", UUID.randomUUID()), route("CANCEL_OUTSIDE_WORK"));
    }
    private long version(UUID request) {
        return db.queryForObject("SELECT version FROM tna.approval_request WHERE tenant_id=? AND id=?", Long.class, tenant, request);
    }
    private String effect(UUID request) {
        return db.queryForObject("SELECT effect_status FROM tna.request_effect WHERE tenant_id=? AND request_id=?", String.class, tenant, request);
    }
    private int flagged(LocalDate from, LocalDate to) {
        return db.queryForObject("""
                SELECT count(*) FROM tna.day_input_revision WHERE tenant_id=? AND employee_id=? AND recalculation_required
                  AND work_date BETWEEN ? AND ?""", Integer.class, tenant, employee.employeeId(), from, to);
    }
    private static String json(String kind, LocalDate from, LocalDate to, String route) {
        return "{\"kind\":\"" + kind + "\",\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"reason\":\"합성 외근\",\"routeToken\":\""
                + route + "\",\"commandId\":\"" + UUID.randomUUID() + "\"}";
    }
    private static int status(Runnable action) { return assertThrows(OrgException.class, action::run).status(); }
    private static String message(Runnable action) { return assertThrows(OrgException.class, action::run).getMessage(); }

    private TnaPrincipal member(String name, Set<String> roles) {
        UUID employeeId = UUID.randomUUID(), account = UUID.randomUUID();
        db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",
                tenant, employeeId, "E-" + employeeId, name, today.minusYears(1));
        db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?, 'synthetic-unused-password-hash')",
                tenant, account, employeeId, account + "@example.test");
        for (String role : roles) db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)", tenant, account, role);
        return new TnaPrincipal(tenant, account, employeeId, 1, roles, Instant.now());
    }

    private static RequestPostProcessor as(TnaPrincipal actor) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
    }
}
```

`NotificationTextTest`에 시험을 더한다.

```java
    @Test void outsideWorkSummaries() {
        assertEquals("사외 근무 12-01~12-02", NotificationText.summary("OUTSIDE_WORK", null, d1, d2));
        assertEquals("사외 근무 취소 12-01", NotificationText.summary("CANCEL_OUTSIDE_WORK", null, d1, d1));
    }
```

- [ ] **Step 2: 실패 확인** — `-Dtest=NotificationTextTest` → "신청 12-01~12-02"로 FAIL. `-Dit.test=OutsideWorkIT` → `submitOutsideWork` 없음으로 컴파일 FAIL.

- [ ] **Step 3: `RequestView`에 사외 근무 종류** — `RequestData.RequestView`의 정식 구성요소 끝(`String companyLeaveName` 뒤)에 `String outsideWorkKind`를 더한다. `REQUEST_SELECT`의 열 순서로 생성자에 맞추므로 SELECT에서도 마지막 열이어야 한다. 23개 인자 생성자의 위임은 끝에 `null`을 더한다.

```java
    public record RequestView(UUID id,UUID targetEmployeeId,String targetEmployeeName,UUID authorAccountId,
            String kind,String status,UUID currentApproverId,String approverName,UUID approverAssignmentId,
            Long approverAssignmentVersion,Instant submittedAt,String reason,UUID predecessorRequestId,
            UUID originalRequestId,UUID leaveBucketId,LocalDate fromDate,LocalDate toDate,boolean exceptional,
            long version,String effectStatus,double quantityDays,UUID routeSnapshotId,UUID attendanceTypeVersionId,
            String formCode,String formName,int currentStep,int totalSteps,boolean legacyForm,String leavePart,String companyLeaveName,
            String outsideWorkKind) {
```

```java
                 approverAssignmentId,approverAssignmentVersion,submittedAt,reason,predecessorRequestId,originalRequestId,leaveBucketId,fromDate,toDate,exceptional,version,effectStatus,quantityDays,routeSnapshotId,attendanceTypeVersionId,null,null,1,1,true,"FULL",null,null);
```

- [ ] **Step 4: 매퍼** — `LeaveWorkflowMapper`:
  - `REQUEST_SELECT`: `company_leave.name AS company_leave_name` 뒤에 `,COALESCE(r.outside_work_kind,outside_original.outside_work_kind) AS outside_work_kind`를 더하고, `LEFT JOIN tna.attendance_type_version company_leave …` 다음 줄에 조인을 더한다.

```sql
        LEFT JOIN tna.approval_request outside_original ON outside_original.tenant_id=r.tenant_id
          AND outside_original.id=r.original_request_id AND r.kind='CANCEL_OUTSIDE_WORK'
```

  - `SCOPE_FILTER`:

```java
    String SCOPE_FILTER = """
        AND (#{scope}='' OR (#{scope}='LEAVE' AND r.kind IN ('LEAVE_DAY','CANCEL_LEAVE'))
                         OR (#{scope}='CORRECTION' AND r.kind='ATTENDANCE_CORRECTION')
                         OR (#{scope}='OUTSIDE_WORK' AND r.kind IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')))
        """;
```

  - `insertRequest`: 열 목록 끝 `form_version_id,total_steps` 뒤에 `,outside_work_kind`, 값 끝 `#{totalSteps}` 뒤에 `,#{r.outsideWorkKind}`.
  - `pendingCancellation`: `kind IN ('CANCEL_LEAVE','CANCEL_OVERTIME','CANCEL_OUTSIDE_WORK')`.
  - `overlappingOvertime` 아래에 겹침 조회 두 개를 더한다.

```java
    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r
          LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
          WHERE r.tenant_id=#{tenant} AND r.target_employee_id=#{employee} AND r.kind='OUTSIDE_WORK'
            AND r.from_date<=#{to} AND r.to_date>=#{from} AND (CAST(#{exceptId} AS uuid) IS NULL OR r.id<>#{exceptId})
            AND (r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE')))
        """)
    boolean overlappingOutsideWork(UUID tenant,UUID employee,LocalDate from,LocalDate to,UUID exceptId);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r
          JOIN tna.leave_request_day d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
          LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
          WHERE r.tenant_id=#{tenant} AND r.target_employee_id=#{employee} AND r.kind='LEAVE_DAY'
            AND d.leave_date BETWEEN #{from} AND #{to} AND d.quantity_days>0 AND coalesce(d.leave_part,'FULL')='FULL'
            AND (r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE')))
        """)
    boolean overlappingFullDayLeave(UUID tenant,UUID employee,LocalDate from,LocalDate to);
```

- [ ] **Step 5: 서비스** — `LeaveWorkflowService`:
  - `isOvertime` 아래에 도우미를 더한다.

```java
    private static boolean isOutsideWork(String kind) {
        return "OUTSIDE_WORK".equals(kind) || "CANCEL_OUTSIDE_WORK".equals(kind);
    }

    /** 근태 유형(attendance_type_version)을 싣지 않는 신청: 연장근무와 사외 근무. */
    private static boolean withoutPolicy(String kind) {
        return isOvertime(kind) || isOutsideWork(kind);
    }
```

  - `submitOvertime` 아래에 제출을 더한다.

```java
    static final Set<String> OUTSIDE_WORK_KINDS=Set.of("FIELD","BUSINESS_TRIP","REMOTE");
    /** 사외 근무(외근·출장·재택) 사전 신청(설계 §2). 오늘(서울)부터 최대 31일, 같은 사원의 사외 근무·하루 휴가와 겹치지 않는다. */
    public UUID submitOutsideWork(TnaPrincipal actor,String kind,LocalDate from,LocalDate to,String inputReason,String routeToken,UUID commandId) {
        String reason=requiredText(inputReason,500,"사외 근무 사유"),action="OUTSIDE_WORK_SUBMIT";
        if(kind==null||!OUTSIDE_WORK_KINDS.contains(kind))throw OrgException.invalid("외근·출장·재택 중 하나를 선택해 주세요.");
        if(from==null||to==null||to.isBefore(from))throw OrgException.invalid("사외 근무 시작일과 종료일을 확인해 주세요.");
        if(ChronoUnit.DAYS.between(from,to)>=31)throw OrgException.invalid("사외 근무는 31일 이내로 신청해 주세요.");
        return commands.execute(actor,commandId,action,"REQUEST",fingerprint(action,kind,from,to,routeToken,reason),reason,"EMPLOYEE",()->{
            if(from.isBefore(today()))throw OrgException.invalid("지난 날은 출퇴근 정정으로 신청해 주세요.");
            var employee=currentEmployee(actor.tenantId(),actor.employeeId(),false);
            employmentDate(employee,from);employmentDate(employee,to);
            mapper.requireOpen(actor.tenantId(),from,to);
            requireFreeOutsideWork(actor.tenantId(),actor.employeeId(),from,to,null);
            var request=createRequest(actor,actor.employeeId(),"OUTSIDE_WORK",from,to,reason,null,null,null,false,commandId,routeToken,null,kind);
            history(actor,request,"SUBMITTED",null,"PENDING",reason,null,request.currentApproverId());
            return new Change(request.id(),null,request(actor.tenantId(),request.id()));
        });
    }
    /** 회사 잠금 안에서 부른다(BusinessCommands.execute). 같은 사원의 동시 제출도 이 검사가 직렬로 돈다. */
    private void requireFreeOutsideWork(UUID tenant,UUID employeeId,LocalDate from,LocalDate to,UUID exceptId) {
        if(mapper.overlappingOutsideWork(tenant,employeeId,from,to,exceptId))
            throw OrgException.conflict("같은 기간에 대기 또는 승인된 사외 근무가 있습니다.");
        if(mapper.overlappingFullDayLeave(tenant,employeeId,from,to))
            throw OrgException.conflict("같은 기간에 대기 또는 승인된 하루 휴가가 있습니다. 반차와는 함께 신청할 수 있습니다.");
    }
```

  - `requestCancellation`(현재 :354-364)을 사외 근무까지 넓힌다.

```java
            boolean overtimeRequest="OVERTIME".equals(original.kind()),outsideRequest="OUTSIDE_WORK".equals(original.kind());
            if((overtimeRequest||outsideRequest) && form.exceptional()) throw OrgException.forbidden();
            if(!(overtimeRequest || outsideRequest || original.kind().equals("LEAVE_DAY"))||!original.status().equals("APPROVED")||!original.effectStatus().equals("EFFECTIVE"))throw OrgException.invalid("현재 유효한 승인 건만 취소 신청할 수 있습니다.");
            currentEmployee(actor.tenantId(),original.targetEmployeeId(),form.exceptional());
            mapper.requireOpen(actor.tenantId(),original.fromDate(),original.toDate());
            if(overtimeRequest) {
                var detail=mapper.overtime(actor.tenantId(),original.id());
                overtime.requireAdvance(detail.workDate(),detail.startTime());
            } else if(!outsideRequest&&!form.exceptional()&&started(actor.tenantId(),original))throw OrgException.invalid("이미 시작한 휴가는 담당자 예외 경로로 요청해 주세요.");
            if(mapper.pendingCancellation(actor.tenantId(),originalId))throw OrgException.conflict("이미 대기 중인 취소가 있습니다.");
            String cancelKind=overtimeRequest?"CANCEL_OVERTIME":outsideRequest?"CANCEL_OUTSIDE_WORK":"CANCEL_LEAVE";
            var r=createRequest(actor,original.targetEmployeeId(),cancelKind,original.fromDate(),original.toDate(),reason,null,original.id(),original.leaveBucketId(),form.exceptional(),form.commandId(),routeToken);
```

  - `decide`: `var policy=isOvertime(before.kind())?null:…`를 `var policy=withoutPolicy(before.kind())?null:attendanceTypes.stored(actor.tenantId(),before);`로 바꾸고, `switch`에 두 줄을 더한다.

```java
                    case "OUTSIDE_WORK" -> approveOutsideWork(actor,before);
                    case "CANCEL_OUTSIDE_WORK" -> approveOutsideWorkCancellation(actor,before);
```

  - `approveOvertimeCancellation` 아래에 효력 처리를 더한다.

```java
    /** 최종 승인: 휴가 신청은 사외 근무와의 겹침을 보지 않으므로 여기서 다시 검사한다. 기간의 날들은 재계산 필요로 표시한다. */
    private void approveOutsideWork(TnaPrincipal actor,RequestView request) {
        var employee=employee(actor.tenantId(),request.targetEmployeeId());
        employmentDate(employee,request.fromDate());employmentDate(employee,request.toDate());
        requireFreeOutsideWork(actor.tenantId(),request.targetEmployeeId(),request.fromDate(),request.toDate(),request.id());
        var evidence=Map.of("kind",request.outsideWorkKind(),"from",request.fromDate().toString(),"to",request.toDate().toString());
        changed(mapper.insertEffect(actor.tenantId(),UUID.randomUUID(),request.id(),request.targetEmployeeId(),null,
                "OUTSIDE_WORK",json.writeValueAsString(List.of(evidence)),null,null,actor.accountId()));
        reviseDays(actor.tenantId(),request.targetEmployeeId(),request.fromDate(),request.toDate());
    }

    private void approveOutsideWorkCancellation(TnaPrincipal actor,RequestView request) {
        var original=request(actor.tenantId(),request.originalRequestId());
        var effect=mapper.requestEffect(actor.tenantId(),original.id());
        if(!"OUTSIDE_WORK".equals(original.kind()) || !request.targetEmployeeId().equals(original.targetEmployeeId())
                || effect==null || !"EFFECTIVE".equals(effect.effectStatus()))
            throw OrgException.conflict("원신청의 승인 효력이 변경되었습니다.");
        changed(mapper.endEffect(actor.tenantId(),effect.id(),"CANCELED"));
        changed(mapper.insertEffect(actor.tenantId(),UUID.randomUUID(),request.id(),request.targetEmployeeId(),null,
                "CANCEL_OUTSIDE_WORK",json.writeValueAsString(List.of(effect.id())),effect.id(),null,actor.accountId()));
        reviseDays(actor.tenantId(),original.targetEmployeeId(),original.fromDate(),original.toDate());
    }

    /** 기간의 날들을 재계산 필요로 표시한다. 결재 직후 재계산(recalculateAfterDecision)이 오늘까지 다시 계산한다. */
    private void reviseDays(UUID tenant,UUID employeeId,LocalDate from,LocalDate to) {
        for(LocalDate date=from;!date.isAfter(to);date=date.plusDays(1))changed(mapper.reviseDay(tenant,employeeId,date,0));
    }
```

  - `createRequest` 두 개(현재 :534-557):

```java
    private RequestView createRequest(TnaPrincipal actor,UUID target,String kind,LocalDate from,LocalDate to,String reason,UUID predecessor,UUID original,UUID bucket,boolean exceptional,UUID commandId,String routeToken) {
        // Cancellation carries the original contract even after its type was disabled for new requests.
        var policy=withoutPolicy(kind)?null:original==null?attendanceTypes.forSubmission(actor.tenantId(),kind,from,to)
                :attendanceTypes.stored(actor.tenantId(),request(actor.tenantId(),original));
        return createRequest(actor,target,kind,from,to,reason,predecessor,original,bucket,exceptional,commandId,routeToken,policy,null);
    }
    private RequestView createRequest(TnaPrincipal actor,UUID target,String kind,LocalDate from,LocalDate to,String reason,UUID predecessor,UUID original,UUID bucket,boolean exceptional,UUID commandId,String routeToken,AttendancePolicy policy,String outsideWorkKind) {
```

    그 안의 결재선 토큰 검사를 `if((withoutPolicy(kind)||routeToken!=null||result.routeVersionId()!=null)&&!Objects.equals(routeToken,preview.routeToken()))`로 바꾸고, `new RequestView(…)`의 마지막 인자 `policy!=null&&policy.systemKind()==null?policy.name():null` 뒤에 `,outsideWorkKind`를 더한다. `submitLeave`의 `createRequest(…,routeToken,input.policy())` 호출 끝에 `,null`을 더한다.

- [ ] **Step 6: 신청서 종류·범위·알림·문구**
  - `FormRouteResolver.form`과 `RequestFormService.KINDS`의 집합에 `"OUTSIDE_WORK","CANCEL_OUTSIDE_WORK"`를 더한다.
  - `RequestScope`: `LEAVE, CORRECTION, OUTSIDE_WORK;`
  - `NotificationText.summary`의 `switch`에 `case "OUTSIDE_WORK" -> "사외 근무";`, `case "CANCEL_OUTSIDE_WORK" -> "사외 근무 취소";`.
  - `WorkspaceQueries.item`의 `switch`에 `case "OUTSIDE_WORK" -> "사외 근무 신청";`, `case "CANCEL_OUTSIDE_WORK" -> "사외 근무 취소";`를 더하고 `cancel` 판정을 `"CANCEL_LEAVE".equals(row.kind()) || "CANCEL_OVERTIME".equals(row.kind()) || "CANCEL_OUTSIDE_WORK".equals(row.kind())`로 넓힌다.

- [ ] **Step 7: 신청현황·상세** — `RequestController`:

```java
    @GetMapping(value = LeaveOperationsQueries.PATH, params = "scope!=LEAVE")
    ModelAndView adminRequests(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required=false) String scope) {
        var parsed = RequestScope.parse(scope);
        if (parsed == null) return new ModelAndView(new RedirectView(LeaveOperationsQueries.DEFAULT_URL, true));
        String title = parsed == RequestScope.OUTSIDE_WORK ? "사외 근무 현황" : "출퇴근 정정 현황";
        return listing(title, flow.adminRequests(actor, parsed)).addObject("requestScope", parsed);
    }
```

`detailPage`의 :151-162를 다음으로 바꾼다(사외 근무는 시작 전후 제한 없이 본인이 취소를 신청한다. 담당자 예외 취소는 휴가에만 있다).

```java
        boolean overtime=r.kind().equals("OVERTIME"),outside=r.kind().equals("OUTSIDE_WORK");
        boolean cancelableEffect=(overtime||outside||r.kind().equals("LEAVE_DAY"))&&r.status().equals("APPROVED")&&r.effectStatus().equals("EFFECTIVE");
        boolean owningAuthor=a.accountId().equals(r.authorAccountId())&&a.employeeId().equals(r.targetEmployeeId());
        var view = new ModelAndView("request/detail").addObject("pageCommand",UUID.randomUUID()).addObject("detail",detail).addObject("request",r).addObject("admin",admin)
                .addObject("ownRequest",a.employeeId().equals(r.targetEmployeeId()))
                .addObject("canDecide",pending&&!detail.reassignmentRequired()&&a.roles().contains("APPROVER")&&a.employeeId().equals(r.currentApproverId())&&!a.employeeId().equals(r.targetEmployeeId())&&!a.accountId().equals(r.authorAccountId()))
                .addObject("canWithdraw",pending&&a.accountId().equals(r.authorAccountId()))
                .addObject("canCancel",cancelableEffect&&owningAuthor&&(overtime
                        ? clock.instant().isBefore(detail.overtime().workDate().atTime(detail.overtime().startTime()).atZone(ZoneId.of("Asia/Seoul")).toInstant())
                        : outside || beforeLeaveStarts(a,detail)))
                .addObject("canCancelException",admin&&cancelableEffect&&r.kind().equals("LEAVE_DAY")).addObject("candidates",admin?approvers.candidates(a):List.of());
        if(cancelableEffect&&(owningAuthor||admin))view.addObject("cancelApproval",flow.formPreview(a,r.targetEmployeeId(),
                overtime?"CANCEL_OVERTIME":outside?"CANCEL_OUTSIDE_WORK":"CANCEL_LEAVE"));
```

- [ ] **Step 8: 직원 화면 API** — `src/main/java/kr/tna/request/OutsideWorkController.java`:

```java
package kr.tna.request;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.request.RequestData.RequestView;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;

/** 직원 '사외 근무 신청'. 결재선 미리보기는 /requests/route-preview?kind=OUTSIDE_WORK를 쓴다. 취소는 신청 상세에서 한다. */
@Controller
public class OutsideWorkController {
    public record Form(String kind, LocalDate from, LocalDate to, String reason, String routeToken, UUID commandId) {}
    public record Page(LocalDate today, List<RequestView> requests) {}
    private static final Set<String> KINDS = Set.of("OUTSIDE_WORK", "CANCEL_OUTSIDE_WORK");
    private final LeaveWorkflowService workflow;
    private final OrgCommands commands;

    public OutsideWorkController(LeaveWorkflowService workflow, OrgCommands commands) {
        this.workflow = workflow;
        this.commands = commands;
    }
    @GetMapping("/me/outside-work")
    ModelAndView employee(@AuthenticationPrincipal TnaPrincipal actor) {
        var rows = workflow.mine(actor).stream().filter(row -> KINDS.contains(row.kind())).limit(50).toList();
        return new ModelAndView("outside-work/employee").addObject("outsideWork", new Page(commands.today(), rows));
    }
    @PostMapping(value = "/me/outside-work/submit", consumes = "application/json")
    ResponseEntity<Map<String, UUID>> submit(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody Form form) {
        UUID id = workflow.submitOutsideWork(actor, form.kind(), form.from(), form.to(), form.reason(), form.routeToken(), form.commandId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("id", id));
    }
    @ExceptionHandler(OrgException.class)
    ResponseEntity<Map<String, String>> error(OrgException e) {
        return ResponseEntity.status(e.status()).cacheControl(CacheControl.noStore()).body(Map.of("message", e.getMessage()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalidInput() { return error(new OrgException(400, "근무 종류와 시작일·종료일을 확인해 주세요.")); }
}
```

`SecurityConfiguration`의 `.requestMatchers("/me/overtime", "/me/overtime/**").hasRole("EMPLOYEE")` 다음 줄에 `.requestMatchers("/me/outside-work", "/me/outside-work/**").hasRole("EMPLOYEE")`. `ReactPageViewResolver`의 `page("overtime/employee", "overtime"), page("overtime/admin", "overtime"),` 다음에 `page("outside-work/employee", "outsideWork"),`.

- [ ] **Step 9: 통과 확인** — `-Dtest=NotificationTextTest` → PASS. `-Dit.test=OutsideWorkIT,OvertimeRecognitionIT,WeeklyOvertimeLimitIT,ApprovalRouteWorkflowIT,ApprovalRecalculationIT,ApprovalNotificationIT,AnnualRequestsWebIT,LeaveOperationsWebIT,ProfileCompanyWebIT,RequestFormManagementIT` → PASS. `-Dtest=WorkspaceQueriesTest,WorkspaceHomeDataTest` → PASS.

- [ ] **Step 10: 커밋** — `feat: submit, approve and cancel outside work requests through the existing workflow`

---

### Task 3: 허용망 밖 출퇴근

**Files:**
- Modify: `src/main/java/kr/tna/clock/ClockMapper.java` (`outsideWork`, `outsideEvent`, `outsideEvents`)
- Modify: `src/main/java/kr/tna/clock/ClockService.java:105-123` (`record`) + 새 메서드 3개
- Modify: `src/main/java/kr/tna/worktime/WorktimeService.java` (`outsideEvents`)
- Modify: `src/main/java/kr/tna/clock/AttendanceController.java:94-107` (`dayPage`), `src/main/java/kr/tna/worktime/WorktimeController.java:40-50` (`result`)
- Modify: `src/main/java/kr/tna/common/web/ReactPageViewResolver.java` (`clock/history`, `worktime/result` 키)
- Modify: `src/test/java/kr/tna/OutsideWorkIT.java`

- [ ] **Step 1: 실패하는 시험** — `OutsideWorkIT`에 더한다.

```java
    @Test void offNetworkClockingNeedsAnEffectiveApprovedOutsideWorkToday() throws Exception {
        var denied = assertThrows(OrgException.class, () -> clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE));
        assertEquals(403, denied.status());
        assertEquals("사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.", denied.getMessage());
        UUID request = submit("FIELD", today, today);
        assertEquals(403, status(() -> clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE)));
        approve(request);
        UUID in = clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE);
        assertEquals(Map.of("source", "OUTSIDE", "network", "", "request", request.toString(), "ip", OUTSIDE), event(in));
        UUID out = clocks.record(employee, "OUT", UUID.randomUUID(), OFFICE);
        assertEquals("IP", event(out).get("source"));
        assertEquals(Map.of(in, "FIELD"), worktime.outsideEvents(employee, employee.employeeId(), today));
        mvc.perform(get("/me/attendance").with(as(employee)).accept(PAGE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outsideWork.kind").value("FIELD"))
                .andExpect(jsonPath("$.data.outsideEvents['" + in + "']").value("FIELD"));
    }

    @Test void approvedCancellationClosesOffNetworkClockingAndKeepsEarlierRecords() {
        UUID request = submit("REMOTE", today, today);
        approve(request);
        UUID in = clocks.record(employee, "IN", UUID.randomUUID(), OUTSIDE);
        approve(cancel(request));
        assertEquals(403, status(() -> clocks.record(employee, "OUT", UUID.randomUUID(), OUTSIDE)));
        assertEquals("OUTSIDE", event(in).get("source"));
        assertNull(clocks.outsideWorkToday(employee));
    }

    private Map<String, String> event(UUID id) {
        return db.queryForMap("""
                SELECT source, coalesce(network_id::text,'') AS network, coalesce(outside_request_id::text,'') AS request, host(validated_ip) AS ip
                FROM tna.attendance_event WHERE tenant_id=? AND id=?""", tenant, id)
                .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().toString()));
    }
```

- [ ] **Step 2: 실패 확인** — `-Dit.test=OutsideWorkIT` → `outsideEvents`, `outsideWorkToday` 없음으로 컴파일 FAIL.

- [ ] **Step 3: 매퍼** — `ClockMapper`의 `event` 아래에 더한다.

```java
    @Select("""
            SELECT r.id AS request_id,r.outside_work_kind AS kind FROM tna.approval_request r
            JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
              AND f.effect_kind='OUTSIDE_WORK' AND f.effect_status='EFFECTIVE'
            WHERE r.tenant_id=#{tenantId} AND r.target_employee_id=#{employeeId} AND r.kind='OUTSIDE_WORK'
              AND r.status='APPROVED' AND r.from_date<=#{date} AND r.to_date>=#{date}
            ORDER BY r.from_date,r.id LIMIT 1
            """)
    OutsideWork outsideWork(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date);
    @Insert("""
            INSERT INTO tna.attendance_event(tenant_id,id,employee_id,event_kind,occurred_at,received_at,
                client_command_id,source,validated_ip,outside_request_id,assigned_work_date)
            VALUES (#{tenantId},#{event.id},#{employeeId},#{event.kind},#{event.occurredAt},#{event.occurredAt},
                #{commandId},'OUTSIDE',CAST(#{address} AS inet),#{requestId},#{event.workDate})
            """)
    int outsideEvent(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("event") Event event,
                     @Param("commandId") UUID commandId,@Param("address") String address,@Param("requestId") UUID requestId);
    @Select("""
            SELECT e.id AS event_id,r.outside_work_kind AS kind FROM tna.attendance_event e
            JOIN tna.approval_request r ON r.tenant_id=e.tenant_id AND r.id=e.outside_request_id
            WHERE e.tenant_id=#{tenantId} AND e.employee_id=#{employeeId} AND e.assigned_work_date=#{date} AND e.source='OUTSIDE'
            """)
    List<OutsideEvent> outsideEvents(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date);
```

파일 끝 record 목록에 `record OutsideWork(UUID requestId,String kind) { }`와 `record OutsideEvent(UUID eventId,String kind) { }`를 더한다.

- [ ] **Step 4: 기록** — `ClockService.record`의 본문을 다음으로 바꾸고, 클래스에 상수와 메서드 3개를 더한다(import `java.util.Map`, `java.util.stream.Collectors`).

```java
    static final String OUTSIDE_DENIED="사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.";
    public UUID record(TnaPrincipal actor,String kind,UUID commandId,String remoteAddress) {
        if(kind==null||!Set.of("IN","OUT").contains(kind))throw OrgException.invalid("출근 또는 퇴근 기록을 선택해 주세요.");
        String action="ATTENDANCE_RECORD";
        return commands.execute(actor,commandId,action,"ATTENDANCE_EVENT",fingerprint(action,kind),"본인 출퇴근 기록","EMPLOYEE",()->{
            String address=AttendanceSettingsService.normalizeAddress(remoteAddress);
            Instant now=clock.instant().truncatedTo(ChronoUnit.MILLIS);
            LocalDate date=now.atZone(SEOUL).toLocalDate();
            String matched=mapper.network(actor.tenantId(),address,now);
            // 허용망 밖은 그날 최종 승인되어 효력이 있는 사외 근무가 있을 때만 받는다(설계 §3). 허용망 안이면 사외 근무일이어도 일반 기록이다.
            var outside=matched==null?mapper.outsideWork(actor.tenantId(),actor.employeeId(),date):null;
            if(matched==null&&outside==null)throw new OrgException(403,OUTSIDE_DENIED);
            if(mapper.recorded(actor.tenantId(),actor.employeeId(),date,kind))
                throw OrgException.conflict(kind.equals("IN")?"오늘 출근은 이미 기록했습니다.":"오늘 퇴근은 이미 기록했습니다.");
            Event event=new Event(UUID.randomUUID(),kind,now,date);
            changed(matched!=null?mapper.event(actor.tenantId(),actor.employeeId(),event,commandId,address,UUID.fromString(matched))
                    :mapper.outsideEvent(actor.tenantId(),actor.employeeId(),event,commandId,address,outside.requestId()));
            changed(mapper.advanceInput(actor.tenantId(),actor.employeeId(),date));
            if(kind.equals("OUT"))autoConfirm(actor.tenantId(),actor.employeeId(),date,actor.accountId());
            return new Change(event.id(),null,event);
        });
    }
    /** 오늘 최종 승인되어 효력이 있는 본인 사외 근무. 없으면 null. */
    public ClockMapper.OutsideWork outsideWorkToday(TnaPrincipal actor) {
        return commands.read(actor,()->mapper.outsideWork(actor.tenantId(),actor.employeeId(),LocalDate.now(clock.withZone(SEOUL))));
    }
    /** Internal use only: 호출하는 쪽이 대상 사원을 인가하고 같은 회사 트랜잭션을 연다. */
    public ClockMapper.OutsideWork outsideWork(UUID tenantId,UUID employeeId,LocalDate date) {
        return mapper.outsideWork(tenantId,employeeId,date);
    }
    /** Internal use only: 그날 사외 출퇴근 기록의 사건 ID → 사외 근무 종류. */
    public Map<UUID,String> outsideEvents(UUID tenantId,UUID employeeId,LocalDate date) {
        return mapper.outsideEvents(tenantId,employeeId,date).stream()
                .collect(Collectors.toMap(ClockMapper.OutsideEvent::eventId,ClockMapper.OutsideEvent::kind));
    }
```

- [ ] **Step 5: 화면 자료** — `WorktimeService`의 `attendanceHistory` 위에 더한다.

```java
    /** 그날 사외 출퇴근 기록의 사건 ID → 사외 근무 종류. 본인 또는 담당자만 읽는다. */
    public Map<UUID,String> outsideEvents(TnaPrincipal actor,UUID employeeId,LocalDate date) {
        UUID owner=target(actor,employeeId);
        return read(actor,owner,()->clocks.outsideEvents(actor.tenantId(),owner,date));
    }
```

`AttendanceController.dayPage`의 `return page;` 바로 앞에 더한다(오늘만 안내를 조회하므로 지난 날짜 시험의 `spy(ClockService)`는 이 메서드를 부르지 않는다).

```java
        page.addObject("outsideEvents",worktime.outsideEvents(actor,actor.employeeId(),d.workDate()));
        if(isToday){var outside=clocks.outsideWorkToday(actor);if(outside!=null)page.addObject("outsideWork",outside);}
```

`WorktimeController.result`의 `var page = …addObject("admin",admin);` 끝에 `.addObject("outsideEvents",worktime.outsideEvents(actor,detail.day().employeeId(),detail.day().workDate()))`를 붙인다. `ReactPageViewResolver`의 `page("clock/history", …, "settlementReturn")`에 `"outsideWork", "outsideEvents"`를, `page("worktime/result", …)`에 `"outsideEvents"`를 더한다.

- [ ] **Step 6: 통과 확인** — `-Dit.test=OutsideWorkIT,AttendanceServiceIT,AttendanceWebIT,AutoBreakConfirmationIT,EmployeeWorkspaceWebIT` → PASS. `-Dtest=AttendanceNavigationTest,AttendanceHistoryTest` → PASS.

- [ ] **Step 7: 커밋** — `feat: accept off-network clock-in on approved outside work days`

---

### Task 4: 출장일 소정근로 인정 (CALC-4)

**Files:**
- Modify: `src/main/java/kr/tna/worktime/WorktimeCalculator.java` (`DayInput.businessTrip`, 출장 처리, `expected`·`tripWork`·`clip`·`union`)
- Modify: `src/main/java/kr/tna/worktime/WorktimeService.java:48,312-319,691-706` (`RULE_VERSION`, `storeResult`, `input`)
- Modify: `src/main/java/kr/tna/worktime/WorktimeMapper.java:208,222` (`'CALC-3'` → `'CALC-4'`)
- Modify: `src/main/java/kr/tna/worktime/AuditSummary.java:39-40`
- Create: `src/test/java/kr/tna/worktime/BusinessTripTest.java`
- Modify: `src/test/java/kr/tna/OutsideWorkIT.java`, `DailyAttendanceResultIT.java:92,96,104`, `OvertimeRecognitionIT.java:80,97`, `worktime/AuditSummaryBatchTest.java`

- [ ] **Step 1: 실패하는 단위 시험** (설계 §8 단위 기준)

```java
package kr.tna.worktime;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import kr.tna.worktime.WorktimeCalculator.*;
import org.junit.jupiter.api.Test;

/** 출장일 소정근로 인정(CALC-4, 설계 2026-11-27-outside-work-design.md §4·§7). */
class BusinessTripTest {
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final LocalDate DAY = LocalDate.of(2026, 11, 30); // 월요일
    static final long MIN = 60_000L, HOUR = 60 * MIN;
    static final AttendanceContext ENDED = new AttendanceContext(true, null);
    final WorktimeCalculator calculator = new WorktimeCalculator();

    static Instant at(int h, int m) { return DAY.atTime(h, m).atZone(SEOUL).toInstant(); }
    static Interval iv(int h1, int m1, int h2, int m2) { return new Interval(at(h1, m1), at(h2, m2)); }
    static ClockEvent in(int h, int m) { return new ClockEvent(UUID.randomUUID(), EventKind.IN, at(h, m)); }
    static ClockEvent out(int h, int m) { return new ClockEvent(UUID.randomUUID(), EventKind.OUT, at(h, m)); }
    static final Schedule NINE_TO_SIX = new Schedule(true, at(9, 0), at(18, 0), List.of(iv(12, 0, 13, 0)));

    DayResult day(List<ClockEvent> events, Confirmation confirmation, List<Interval> overtime, double leave,
                  AttendanceContext context, boolean trip) {
        return calculator.day(new DayInput(DAY, events, List.of(NINE_TO_SIX), DayKind.WORKDAY, true, 1, 0, confirmation,
                false, leave, leave, overtime, trip), context);
    }

    @Test void aTripDayWithoutRecordsCountsTheScheduledWorkWithoutAbsence() {
        var result = day(List.of(), null, List.of(), 0, ENDED, true);
        assertEquals(8 * HOUR, result.actualWorkMillis());
        assertEquals(Attendance.NONE, result.attendance());
        assertEquals(Status.CALCULATED, result.status());
        assertTrue(result.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
        assertFalse(result.reasons().contains("MISSING_CLOCK_IN"));
        assertFalse(result.reasons().contains("ABSENT"));
    }

    @Test void aSingleRecordExtendsTheScheduledWorkAndIsNotMissingTheOtherSide() {
        var result = day(List.of(in(7, 0)), null, List.of(), 0, ENDED, true);
        assertEquals(10 * HOUR, result.actualWorkMillis()); // 07~12, 13~18
        assertEquals(2 * HOUR, result.outsideScheduleMillis());
        assertFalse(result.reasons().contains("MISSING_CLOCK_OUT"));
    }

    @Test void lateRecordsAreNotJudgedAndApprovedOvertimeStillNeedsActualWork() {
        var confirmation = new Confirmation(1, 0, true, List.of(iv(12, 0, 13, 0)));
        var result = day(List.of(in(10, 0), out(21, 0)), confirmation, List.of(iv(18, 0, 21, 0)), 0, ENDED, true);
        assertEquals(11 * HOUR, result.actualWorkMillis()); // 09~12, 13~21
        assertEquals(3 * HOUR, result.approvedOvertimeMillis());
        assertEquals(Attendance.NONE, result.attendance());
        assertFalse(result.reasons().contains("LATE"));
    }

    @Test void recordsOutsideTheScheduleAreAddedWithTheGapAsBreak() {
        var result = day(List.of(in(19, 0), out(21, 0)), null, List.of(), 0, ENDED, true);
        assertEquals(10 * HOUR, result.actualWorkMillis()); // 09~12, 13~18, 19~21
        assertEquals(2 * HOUR, result.confirmedBreakMillis());
    }

    @Test void aMorningHalfDayLeaveLeavesOnlyTheAfternoonScheduled() {
        var result = day(List.of(), null, List.of(), 0.5, new AttendanceContext(true, "AM"), true);
        assertEquals(5 * HOUR, result.actualWorkMillis()); // 13~18
        assertNull(result.attendance().absence());
    }

    @Test void aTripOnANonWorkdayUsesRecordsOnly() {
        var rest = new Schedule(false, null, null, List.of());
        var result = calculator.day(new DayInput(DAY, List.of(), List.of(rest), DayKind.NON_WORKDAY, true, 0, 0, null,
                false, 0, 0, List.of(), true), ENDED);
        assertEquals(0L, result.actualWorkMillis());
        assertEquals(Status.NO_SCHEDULED_WORK, result.status());
        assertFalse(result.reasons().contains("BUSINESS_TRIP_SCHEDULED_WORK"));
    }

    @Test void fieldAndRemoteWorkKeepTheAbsenceJudgement() {
        assertEquals("FULL", day(List.of(), null, List.of(), 0, ENDED, false).attendance().absence());
    }

    @Test void aPendingCorrectionStillWaitsForReview() {
        var result = calculator.day(new DayInput(DAY, List.of(), List.of(NINE_TO_SIX), DayKind.WORKDAY, true, 1, 0, null,
                true, 0, 0, List.of(), true), ENDED);
        assertNull(result.actualWorkMillis());
        assertTrue(result.reasons().contains("PENDING_CORRECTION"));
    }
}
```

`OutsideWorkIT`에 결재 직후 재계산 시험을 더한다.

```java
    @Test void businessTripApprovalCountsTheScheduledDayAndCancellationRemovesIt() throws Exception {
        UUID request = submit("BUSINESS_TRIP", today, today);
        approveOverHttp(request);
        var trip = latestToday();
        assertEquals(28_800_000L, trip.get("actual_work_millis")); // 08~17, 휴게 12~13
        assertNull(trip.get("absence"));
        assertEquals("CALC-4", trip.get("rule_version"));
        assertTrue(trip.get("reason_codes").toString().contains("BUSINESS_TRIP_SCHEDULED_WORK"), trip.get("reason_codes").toString());
        approveOverHttp(cancel(request));
        assertNull(latestToday().get("actual_work_millis"));
    }

    private void approveOverHttp(UUID request) throws Exception {
        mvc.perform(post("/requests/{id}/approve", request).with(as(approver)).with(csrf())
                        .param("expectedVersion", Long.toString(version(request))).param("reason", "합성 최종 승인")
                        .param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther());
    }

    private Map<String, Object> latestToday() {
        return db.queryForMap("""
                SELECT actual_work_millis, absence, rule_version, reason_codes::text AS reason_codes FROM tna.day_result
                WHERE tenant_id=? AND employee_id=? AND work_date=? ORDER BY result_revision DESC LIMIT 1""",
                tenant, employee.employeeId(), today);
    }
```

`DailyAttendanceResultIT:92,96,104`와 `OvertimeRecognitionIT:80,97`의 `"CALC-3"` 기대값을 `"CALC-4"`로 바꾼다. `AuditSummaryBatchTest`의 CALC-3 단언 아래에 `assertEquals("CALC-4", AuditSummary.project("{\"engineVersion\":\"CALC-4\"}").get("engineVersion"));`를 더한다.

- [ ] **Step 2: 실패 확인** — `-Dtest=BusinessTripTest,AuditSummaryBatchTest` → 13개 인자 `DayInput` 없음으로 컴파일 FAIL.

- [ ] **Step 3: 계산기** — `WorktimeCalculator`:
  - 클래스 주석을 `/** Pure CALC-4 arithmetic. … */`로 바꾼다.
  - 상수: `SELECTIVE_SETTLEMENT` 아래에 `private static final String BUSINESS_TRIP = "BUSINESS_TRIP_SCHEDULED_WORK";`와 `private static final UUID TRIP_IN = new UUID(0L, 1L), TRIP_OUT = new UUID(0L, 2L);`를 두고, `INFORMATIONAL` 집합에 `BUSINESS_TRIP`을 더한다.
  - `DayInput`: 정식 구성요소 끝에 `boolean businessTrip`을 더하고, 지금의 12개 인자 생성자를 위임 생성자로 둔다(기존 호출과 시험은 그대로 컴파일된다).

```java
    public record DayInput(LocalDate workDate, List<ClockEvent> events, List<Schedule> schedules,
                           DayKind dayKind, boolean generalRuleReviewed, long inputRevision, long reviewRevision,
                           Confirmation confirmation, boolean pendingCorrection, double approvedLeaveDays, double paidLeaveDays,
                           List<Interval> approvedOvertime, boolean businessTrip) {
        public DayInput {
            if (approvedOvertime == null) approvedOvertime = List.of();
        }
        public DayInput(LocalDate workDate, List<ClockEvent> events, List<Schedule> schedules, DayKind dayKind,
                boolean generalRuleReviewed, long inputRevision, long reviewRevision, Confirmation confirmation,
                boolean pendingCorrection, double approvedLeaveDays, double paidLeaveDays, List<Interval> approvedOvertime) {
            this(workDate, events, schedules, dayKind, generalRuleReviewed, inputRevision, reviewRevision,
                    confirmation, pendingCorrection, approvedLeaveDays, paidLeaveDays, approvedOvertime, false);
        }
```

    (나머지 11·10개 인자 생성자는 그대로 둔다.)
  - `day(…)`의 `boolean judged = …;` 바로 다음에 출장 처리를 넣는다.

```java
        // 출장일(CALC-4, 설계 §4): 반차를 뺀 소정근로 구간과 기록 구간의 합을 '확인된 출퇴근 하나'로 바꿔 아래 계산을 그대로 쓴다.
        // 지각·조퇴·결근은 판정하지 않는다. 대기 정정·중복·잘못된 기록은 지금처럼 검토로 남긴다.
        Confirmation confirmation = input.confirmation();
        if (judged && input.businessTrip()) {
            judged = false;
            var work = !input.pendingCorrection() && ins.size() <= 1 && outs.size() <= 1
                    ? tripWork(input, schedule, scheduledWork, context.leavePart(), ins, outs) : null;
            if (work != null) {
                Instant start = work.getFirst().start(), end = work.getLast().end();
                ins = List.of(new ClockEvent(TRIP_IN, EventKind.IN, start));
                outs = List.of(new ClockEvent(TRIP_OUT, EventKind.OUT, end));
                noEvents = false;
                confirmation = new Confirmation(input.inputRevision(), input.reviewRevision(), true, subtract(new Interval(start, end), work));
                reasons.add(BUSINESS_TRIP);
            }
        }
```

    기록이 있는 분기 안의 `Confirmation confirmation=input.confirmation();` 줄(현재 :184)은 **지운다**(위 지역 변수를 쓴다. 남겨 두면 같은 이름 재선언으로 컴파일 오류).
  - 지각·조퇴 블록의 기준 시각 계산(현재 :228-234, `Instant expectedStart = …`부터 `if ("PM".equals(…)) expectedEnd = …;`까지)을 다음 두 줄로 바꾼다.

```java
            var window = expected(schedule, context.leavePart());
            Instant expectedStart = window.start(), expectedEnd = window.end();
```

  - `checkedBreaks`의 정렬·합치기 부분을 `union`으로 옮기고, 도우미를 더한다.

```java
    private static List<Interval> checkedBreaks(List<Interval> intervals,Interval bounds) {
        if (intervals==null) return null;
        for (var interval:intervals) {
            if (interval==null || !valid(interval.start(),interval.end()) || interval.start().isBefore(bounds.start())
                    || interval.end().isAfter(bounds.end())) return null;
        }
        return union(intervals);
    }
    private static List<Interval> union(List<Interval> intervals) {
        var sorted=intervals.stream().sorted(Comparator.comparing(Interval::start)).toList();
        var union=new ArrayList<Interval>();
        for (var interval:sorted) {
            if (union.isEmpty() || union.getLast().end().isBefore(interval.start())) union.add(interval);
            else {
                var previous=union.removeLast();
                union.add(new Interval(previous.start(),previous.end().isAfter(interval.end())?previous.end():interval.end()));
            }
        }
        return union;
    }
    private static List<Interval> clip(List<Interval> intervals, Interval window) {
        var result = new ArrayList<Interval>();
        for (var interval : intervals) {
            Instant start = interval.start().isAfter(window.start()) ? interval.start() : window.start();
            Instant end = interval.end().isBefore(window.end()) ? interval.end() : window.end();
            if (start.isBefore(end)) result.add(new Interval(start, end));
        }
        return result;
    }
    /** 지각·조퇴와 출장 인정의 기준 구간. 반차면 가운데 시각 전에 시작하는 첫 휴게(없으면 가운데 시각)에서 나눈다. */
    private static Interval expected(Schedule schedule, String leavePart) {
        Instant start = schedule.start(), end = schedule.end();
        Instant middle = start.plus(Duration.between(start, end).dividedBy(2));
        Interval first = schedule.plannedBreaks().stream().filter(b -> b.start().isBefore(middle))
                .min(Comparator.comparing(Interval::start)).orElse(null);
        if ("AM".equals(leavePart)) start = first == null ? middle : first.end();
        if ("PM".equals(leavePart)) end = first == null ? middle : first.start();
        return new Interval(start, end);
    }
    /**
     * 출장일 실근로 구간. 반차를 뺀 소정근로 구간에 기록 구간을 합친다. 기록이 하나뿐이면 빠진 쪽은 예정 시각이다.
     * 기록 구간의 휴게는 유효한 근로 확인이 있으면 그 휴게, 없으면 예정 휴게를 구간으로 자른 것이다. 기록이 잘못되면 null.
     */
    private static List<Interval> tripWork(DayInput input, Schedule schedule, List<Interval> scheduledWork, String leavePart,
                                           List<ClockEvent> ins, List<ClockEvent> outs) {
        var parts = new ArrayList<>(clip(scheduledWork, expected(schedule, leavePart)));
        if (!ins.isEmpty() || !outs.isEmpty()) {
            Instant start = ins.isEmpty() ? schedule.start() : ins.getFirst().occurredAt();
            Instant end = outs.isEmpty() ? schedule.end() : outs.getFirst().occurredAt();
            if (!start.isBefore(end) || !sameDay(start, end, input.workDate())) return null;
            var bounds = new Interval(start, end);
            var c = input.confirmation();
            boolean confirmed = !ins.isEmpty() && !outs.isEmpty() && c != null && c.presenceAsWork() && c.actualBreaks() != null
                    && c.confirmedInputRevision() == input.inputRevision() && c.reviewRevision() <= input.reviewRevision();
            var breaks = checkedBreaks(clip(confirmed ? c.actualBreaks() : schedule.plannedBreaks(), bounds), bounds);
            if (breaks == null) return null;
            parts.addAll(subtract(bounds, breaks));
        }
        return union(parts);
    }
```

- [ ] **Step 4: 단위 통과 확인** — `-Dtest=BusinessTripTest,ApprovedOvertimeTest,AttendanceJudgementTest,SelectiveWorktimeTest,WorktimeCalculatorTest` → PASS.

- [ ] **Step 5: 서비스·규칙 버전**
  - `WorktimeService.RULE_VERSION="CALC-4"`. `calculateDatesAsSystem` 주석의 "CALC-3 결과"를 "CALC-4 결과"로.
  - `WorktimeMapper:208`(`insertRun`)과 `:222`(`insertResult`)의 `'CALC-3'`을 `'CALC-4'`로.
  - `AuditSummary`의 `ruleVersion`·`engineVersion` 목록을 `names("CALC-1 CALC-2 CALC-3 CALC-4")`로.
  - `WorktimeService.input`에서 `var day=new DayInput(…,approvedOvertime);`를 다음으로 바꾼다(같은 조회를 출퇴근 허용과 같이 쓴다).

```java
        var outside=clocks.outsideWork(tenant,employee.id(),date);
        var day=new DayInput(base.workDate(),base.events(),base.schedules(),base.dayKind(),base.generalRuleReviewed(),base.inputRevision(),
                base.reviewRevision(),base.confirmation(),base.pendingCorrection(),base.approvedLeaveDays(),base.paidLeaveDays(),approvedOvertime,
                outside!=null&&"BUSINESS_TRIP".equals(outside.kind()));
```

  - `storeResult`의 `refs.put("paidLeaveDays",…);` 다음에 `refs.put("businessTrip",input.day().businessTrip());`. 승인·취소는 `reviseDay`로 검토 개정을 올리므로 출처 지문(`source`)은 바꾸지 않아도 예전 결과가 '현재 아님'이 된다.

- [ ] **Step 6: 통과 확인** — `-Dtest=BusinessTripTest,AuditSummaryBatchTest` → PASS. `-Dit.test=OutsideWorkIT,DailyAttendanceResultIT,OvertimeRecognitionIT,ApprovalRecalculationIT,DailyAttendanceBatchIT,MonthCloseExportIT,WeeklyHoursWebIT` → PASS.

- [ ] **Step 7: 커밋** — `feat: count scheduled work on approved business trip days (CALC-4)`

---

### Task 5: 화면 (신청 화면, 출퇴근 안내, 신청현황·상세, '사외' 표시)

**Files:**
- Create: `frontend/src/pages/OutsideWorkPage.tsx`, `frontend/src/pages/OutsideWorkPage.test.tsx`
- Modify: `frontend/src/pages/leavePart.ts`, `WorkflowTypes.ts`, `WorkflowPages.tsx`, `WorkflowPages.test.tsx`, `WorkspaceHome.tsx:59`, `WorkspaceHome.test.tsx:124`, `RequestFormPage.tsx:8`
- Modify: `frontend/src/navigation.ts`, `frontend/src/navigation.test.ts`, `frontend/src/App.tsx`

- [ ] **Step 1: 실패하는 React 시험** — `OutsideWorkPage.test.tsx`:

```tsx
// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { OutsideWorkPage } from './OutsideWorkPage';

const csrf = { parameterName: '_csrf', headerName: 'X-CSRF-TOKEN', token: 'token' };
const row = { id: 'r1', kind: 'OUTSIDE_WORK', outsideWorkKind: 'BUSINESS_TRIP', fromDate: '2026-12-01', toDate: '2026-12-03',
  status: 'APPROVED', effectStatus: 'EFFECTIVE', currentStep: 1, totalSteps: 1 };
const draw = (requests: unknown[] = []) => render(<OutsideWorkPage page="outside-work/employee"
  data={{ outsideWork: { today: '2026-11-27', requests } }} csrf={csrf} reload={() => {}} />);
const route = { eligible: true, routeToken: 'route', steps: [{ role: '결재자', approverName: '김팀장' }] };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('결재선을 확인한 뒤 종류·기간·사유를 같은 명령으로 다시 제출할 수 있다', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(route)))
    .mockRejectedValueOnce(new Error('offline')).mockRejectedValueOnce(new Error('offline'));
  vi.stubGlobal('fetch', fetcher);
  draw();
  fireEvent.change(screen.getByLabelText('근무 종류'), { target: { value: 'BUSINESS_TRIP' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-11-29' } });
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '부산 고객사 점검' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  const review = await screen.findByRole('region', { name: '제출 전 확인' });
  expect(review.textContent).toContain('출장 · 2026-11-27 ~ 2026-11-29');
  expect(review.textContent).toContain('김팀장');
  expect(fetcher.mock.calls[0][0]).toBe('/requests/route-preview?kind=OUTSIDE_WORK');
  fireEvent.click(screen.getByRole('button', { name: '사외 근무 제출' }));
  fireEvent.click(await screen.findByRole('button', { name: '같은 신청 다시 제출' }));
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(3));
  expect(fetcher.mock.calls[1][0]).toBe('/me/outside-work/submit');
  expect(fetcher.mock.calls[1][1].headers[csrf.headerName]).toBe('token');
  expect(fetcher.mock.calls[1][1].body).toBe(fetcher.mock.calls[2][1].body);
  expect(JSON.parse(fetcher.mock.calls[1][1].body)).toMatchObject({ kind: 'BUSINESS_TRIP', from: '2026-11-27', to: '2026-11-29',
    reason: '부산 고객사 점검', routeToken: 'route' });
});

it('서버가 거절한 이유를 보여 주고 제출 단계를 닫는다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(route)))
    .mockResolvedValueOnce(new Response(JSON.stringify({ message: '같은 기간에 대기 또는 승인된 사외 근무가 있습니다.' }), { status: 409 })));
  draw();
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '외근' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  fireEvent.click(await screen.findByRole('button', { name: '사외 근무 제출' }));
  expect((await screen.findByRole('alert')).textContent).toBe('같은 기간에 대기 또는 승인된 사외 근무가 있습니다.');
  expect(screen.queryByRole('button', { name: '사외 근무 제출' })).toBeNull();
});

it('결재선을 쓸 수 없으면 서버 안내를 보이고 제출 단계를 열지 않는다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ eligible: false, message: '사용 중인 신청서가 없습니다.', steps: [] }))));
  draw();
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '재택' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  expect((await screen.findByRole('alert')).textContent).toBe('사용 중인 신청서가 없습니다.');
  expect(screen.queryByRole('region', { name: '제출 전 확인' })).toBeNull();
});

it('시작일은 오늘부터 고르고 최근 신청을 종류·기간·상태와 상세 링크로 보여 준다', () => {
  draw([row, { ...row, id: 'r2', kind: 'CANCEL_OUTSIDE_WORK', status: 'PENDING', effectStatus: 'NONE' }]);
  expect(screen.getByLabelText('시작일').getAttribute('min')).toBe('2026-11-27');
  expect(screen.getByText('출장(사외 근무)')).toBeTruthy();
  expect(screen.getByText('출장(사외 근무) 취소')).toBeTruthy();
  expect(screen.getAllByText('2026-12-01 ~ 2026-12-03')).toHaveLength(2);
  expect(screen.getAllByRole('link', { name: '상세 보기' })[0].getAttribute('href')).toBe('/requests/r1');
});
```

`WorkflowPages.test.tsx` 끝에 더한다.

```tsx
it('오늘 승인된 사외 근무를 안내하고 사외 기록에 종류를 붙인다', async () => {
  const view = await render('clock/history', { day: confirmable, today: day.workDate, isToday: true, inCommand: 'in-cmd',
    outCommand: 'out-cmd', eventTimes: {}, confirmationForm, outsideWork: { requestId: 'trip', kind: 'BUSINESS_TRIP' },
    outsideEvents: { 'in-1': 'BUSINESS_TRIP' } });
  expect(view.container.textContent).toContain('오늘 출장(사외 근무)으로 어디서나 출퇴근할 수 있습니다.');
  const grid = view.getByRole('grid', { name: '출퇴근 기록' });
  expect(grid.querySelector('[row-id="in-1"]')?.textContent).toContain('출근 · 사외(출장)');
  expect(grid.querySelector('[row-id="out-1"]')?.textContent).not.toContain('사외');
});
it('계산 근거의 원천 사건에도 사외 표시를 붙인다', async () => {
  const view = await render('worktime/result', { month: '2026-10', admin: true, times: { '확인 실근로': '8시간' },
    outsideEvents: { 'in-1': 'REMOTE' },
    detail: { day: { ...day, id: 'result-1', result, resultRevision: 1, ruleVersion: 'CALC-4', current: true },
      completeEvidence: true, latestVersion: true, latestResultId: 'result-1', clock: confirmable, run: null, policy: null,
      assessment: null, employment: null, leaveEffects: [], pendingCorrections: [] } });
  const grid = view.getByRole('grid', { name: '당시 원천 출퇴근' });
  expect(grid.querySelector('[row-id="in-1"]')?.textContent).toContain('IN · 사외(재택)');
});
it('사외 근무 상세는 종류와 전체 기간 취소 안내, 내 신청 화면 링크를 보인다', async () => {
  const view = await render('request/detail', { request: { ...request, kind: 'OUTSIDE_WORK', outsideWorkKind: 'BUSINESS_TRIP',
    status: 'APPROVED', effectStatus: 'EFFECTIVE' }, detail: { days: [], history: [] }, ownRequest: true, canCancel: true,
    pageCommand: 'c', candidates: [] });
  expect(view.container.textContent).toContain('출장(사외 근무)');
  expect(view.container.textContent).toContain('승인된 사외 근무 기간 전체의 취소를 요청합니다.');
  expect(view.getByRole('link', { name: '내 사외 근무 신청' }).getAttribute('href')).toBe('/me/outside-work');
});
```

`navigation.test.ts`:
  - 전체 링크 배열에서 `'/me/overtime'` 뒤에 `'/me/outside-work'`, `'/admin/overtime'` 뒤에 `'/admin/requests?scope=OUTSIDE_WORK'`를 넣는다. `toBe(39)` → `toBe(41)`. `links(['EMPLOYEE'])).toHaveLength(10)` → `11`.
  - 새 시험:

```ts
  it('사외 근무 신청과 상세는 신청 화면과 신청현황 범위로 돌아간다', () => {
    expect(getNavigationContext('outside-work/employee', '/me/outside-work')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['내 업무', '근태관리', '사외 근무 신청']);
    expect(getNavigationContext('request/detail', '/requests/a', { request: { kind: 'OUTSIDE_WORK' }, ownRequest: true })?.href)
      .toBe('/me/outside-work');
    expect(getNavigationContext('request/detail', '/requests/a', { request: { kind: 'CANCEL_OUTSIDE_WORK' }, admin: true })?.href)
      .toBe('/admin/requests?scope=OUTSIDE_WORK');
    expect(getNavigationContext('request/list', '/admin/requests?scope=OUTSIDE_WORK', { requestScope: 'OUTSIDE_WORK' })?.breadcrumbs.at(-1)?.label)
      .toBe('사외 근무 현황');
  });
```

`WorkspaceHome.test.tsx:124`의 `[403, '허용된 네트워크에서만 출퇴근을 기록할 수 있습니다.']`를 `[403, '사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.']`로 바꾼다.

- [ ] **Step 2: 실패 확인** — `cd frontend; npx vitest run src/pages/OutsideWorkPage.test.tsx src/pages/WorkflowPages.test.tsx src/navigation.test.ts src/pages/WorkspaceHome.test.tsx` → `OutsideWorkPage` 없음, 문구·메뉴 불일치로 FAIL.

- [ ] **Step 3: 종류 이름** — `leavePart.ts`:

```ts
export const outsideWorkNames: Record<string, string> = { FIELD: '외근', BUSINESS_TRIP: '출장', REMOTE: '재택' };

const otherRequests: Record<string, string> = {
  ATTENDANCE_CORRECTION: '출퇴근·휴게 정정',
  OVERTIME: '연장근무',
  CANCEL_OVERTIME: '연장근무 취소',
  OUTSIDE_WORK: '사외 근무',
  CANCEL_OUTSIDE_WORK: '사외 근무 취소',
};

/** 사외 출퇴근 기록 표시. 사외 근무 종류가 아니면 null. */
export const outsideRecordLabel = (kind?: string | null) =>
  kind && Object.hasOwn(outsideWorkNames, kind) ? `사외(${outsideWorkNames[kind]})` : null;

export function requestKindName(kind: string, part?: LeavePart | null, companyLeaveName?: string | null, outsideWorkKind?: string | null) {
  if ((kind === 'OUTSIDE_WORK' || kind === 'CANCEL_OUTSIDE_WORK') && outsideWorkKind && Object.hasOwn(outsideWorkNames, outsideWorkKind))
    return `${outsideWorkNames[outsideWorkKind]}(사외 근무)${kind === 'CANCEL_OUTSIDE_WORK' ? ' 취소' : ''}`;
  if (companyLeaveName && (kind === 'LEAVE_DAY' || kind === 'CANCEL_LEAVE')) {
```

(함수의 나머지는 그대로다.)

- [ ] **Step 4: 신청 화면** — `OutsideWorkPage.tsx`(연장근무 화면의 `ot-*` 클래스를 재사용해 촘촘한 표·모바일 카드 모양을 그대로 쓴다):

```tsx
import { useRef, useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import type { CsrfToken, PageProps } from '../types';
import { fmtDate } from '../ui';
import { outsideWorkNames, requestKindName } from './leavePart';
import './OvertimePage.css';

interface Row { id: string; kind: string; outsideWorkKind?: string | null; fromDate: string; toDate: string;
  status: string; effectStatus: string; currentStep?: number; totalSteps?: number }
interface Model { today: string; requests: Row[] }
interface Route { eligible: boolean; message?: string | null; routeToken?: string | null; steps: { role?: string; approverName: string }[] }
const statuses: Record<string, string> = { PENDING: '결재 대기', APPROVED: '승인', REJECTED: '반려', WITHDRAWN: '철회' };
class HttpError extends Error {
  constructor(message: string, readonly status: number) { super(message); }
}
async function call<T>(path: string, csrf: CsrfToken, body?: unknown): Promise<T> {
  const res = await fetch(path, body === undefined ? { credentials: 'same-origin', headers: { Accept: 'application/json' } }
    : { method: 'POST', credentials: 'same-origin', body: JSON.stringify(body),
      headers: { 'Content-Type': 'application/json', Accept: 'application/json', [csrf.headerName]: csrf.token } });
  if (res.redirected || res.status === 401 || res.status === 403) throw new HttpError('로그인 상태와 신청 권한을 확인해 주세요.', 403);
  if (!res.ok) {
    const error = await res.json().catch(() => ({}));
    throw new HttpError(error.message || '요청을 처리할 수 없습니다.', res.status);
  }
  return res.json();
}

function Compose({ today, csrf }: { today: string; csrf: CsrfToken }) {
  const [kind, setKind] = useState('FIELD');
  const [from, setFrom] = useState(today);
  const [to, setTo] = useState(today);
  const [reason, setReason] = useState('');
  const [route, setRoute] = useState<Route>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [uncertain, setUncertain] = useState(false);
  const commandId = useRef('');
  function clear() { setRoute(undefined); setError(''); setUncertain(false); }
  async function preview() {
    setBusy(true); setError('');
    try {
      const result = await call<Route>('/requests/route-preview?kind=OUTSIDE_WORK', csrf);
      if (!result.eligible) { setError(result.message || '결재선을 확인할 수 없습니다.'); return; }
      setRoute(result); commandId.current = crypto.randomUUID();
    } catch (e) {
      setError(e instanceof HttpError ? e.message : '결재선을 불러올 수 없습니다. 다시 시도해 주세요.');
    } finally { setBusy(false); }
  }
  async function submit() {
    if (!route) return;
    setBusy(true); setError('');
    try {
      const result = await call<{ id: string }>('/me/outside-work/submit', csrf,
        { kind, from, to, reason, routeToken: route.routeToken, commandId: commandId.current });
      location.assign('/requests/' + encodeURIComponent(result.id));
    } catch (e) {
      if (!(e instanceof HttpError) || e.status >= 500) {
        setUncertain(true); setError('제출 결과를 확인할 수 없습니다. 같은 신청으로 다시 확인해 주세요.');
      } else { clear(); setError(e.message); }
    } finally { setBusy(false); }
  }
  return <section className="wl-section ot-compose"><h2>신청서</h2>
    <form onSubmit={e => { e.preventDefault(); void preview(); }}>
      <fieldset disabled={busy || uncertain} onChange={clear}>
        <label>근무 종류<select className="t-select" value={kind} onChange={e => setKind(e.target.value)}>
          {Object.entries(outsideWorkNames).map(([value, name]) => <option key={value} value={value}>{name}</option>)}</select></label>
        <div className="ot-times">
          <label>시작일<input required type="date" className="t-input" min={today} value={from}
            onChange={e => { setFrom(e.target.value); if (to < e.target.value) setTo(e.target.value); }} /></label>
          <label>종료일<input required type="date" className="t-input" min={from} value={to} onChange={e => setTo(e.target.value)} /></label>
        </div>
        <p>출장일은 출퇴근 기록이 없어도 소정근로를 인정합니다. 외근·재택은 출퇴근 기록으로 계산합니다. 최대 31일까지 신청합니다.</p>
        <label>사유<textarea className="t-input" required maxLength={500} rows={2} value={reason} onChange={e => setReason(e.target.value)} /></label>
        <button type="submit" className="t-btn" disabled={!reason.trim()}>결재선 확인</button>
      </fieldset>
      {route && <section aria-label="제출 전 확인" className="ot-review"><h3>제출 전 확인</h3>
        <p>{outsideWorkNames[kind]} · {from} ~ {to}</p>
        <ol>{route.steps.map((step, i) => <li key={i}>{step.role && step.role + ' · '}{step.approverName}</li>)}</ol>
        <button type="button" className="t-btn primary" disabled={busy} onClick={() => void submit()}>
          {uncertain ? '같은 신청 다시 제출' : '사외 근무 제출'}</button>
      </section>}
      {error && <p role="alert">{error}</p>}
    </form>
  </section>;
}

function Rows({ rows }: { rows: Row[] }) {
  return <section className="wl-section"><h2>내 사외 근무 신청</h2>
    {!rows.length ? <p>신청한 사외 근무가 없습니다.</p> : <table className="ot-rows">
      <thead><tr>{['종류', '기간', '처리 상태', '상세'].map(h => <th scope="col" key={h}>{h}</th>)}</tr></thead>
      <tbody>{rows.map(r => <tr key={r.id}>
        <td data-label="종류">{requestKindName(r.kind, null, null, r.outsideWorkKind)}</td>
        <td data-label="기간">{fmtDate(r.fromDate)} ~ {fmtDate(r.toDate)}</td>
        <td data-label="처리 상태">{r.effectStatus === 'CANCELED' ? '취소됨' : statuses[r.status] ?? r.status}
          {r.status === 'PENDING' && r.totalSteps ? ` · ${r.currentStep}/${r.totalSteps}단계` : ''}</td>
        <td data-label="상세"><a href={'/requests/' + encodeURIComponent(r.id)}>상세 보기</a></td>
      </tr>)}</tbody></table>}
    <p className="t-muted">승인된 사외 근무의 취소는 상세 화면에서 신청합니다.</p>
  </section>;
}

export function OutsideWorkPage({ page, data, csrf }: PageProps) {
  if (page !== 'outside-work/employee') return null;
  const m = data.outsideWork as Model;
  return <div className="ot-page"><PageHeader title="사외 근무 신청" />
    <Compose today={m.today} csrf={csrf} /><Rows rows={m.requests} /></div>;
}
```

- [ ] **Step 5: 형식·상세·목록·출퇴근** — `WorkflowTypes.ts`:
  - `RequestView`에 `outsideWorkKind?: string | null;`
  - `ClockModel`에 `outsideWork?: { requestId: string; kind: string } | null;`와 `outsideEvents?: Record<string, string>;`
  - `ResultModel`에 `outsideEvents?: Record<string, string>;`

  `WorkflowPages.tsx`(import에 `outsideRecordLabel`, `outsideWorkNames`를 `./leavePart`에서 더한다):
  - `RequestRows`의 두 `requestKindName(…,…companyLeaveName)` 호출 끝에 `,data.outsideWorkKind` / `,request.outsideWorkKind`를 더한다.
  - `RequestDetailPage`: `const outside = r.kind === 'OUTSIDE_WORK' || r.kind === 'CANCEL_OUTSIDE_WORK';`를 `overtime` 아래에 두고, `kindName`을 `requestKindName(r.kind,r.leavePart,r.companyLeaveName,r.outsideWorkKind)`로, `effectName`의 `CANCELED: overtime ? …`를 `CANCELED: overtime || outside ? '취소됨' : '효력 취소'`로 바꾼다. 복귀 링크의 `{overtime ? <>…</> : <a …>내 신청 </a>}`를 다음으로 바꾼다.

```tsx
          {overtime ? <>
            {m.admin && <a className="t-btn t-request-detail-back" href="/admin/overtime">연장근무 신청현황</a>}
            {m.ownRequest && <a className="t-btn t-request-detail-back" href="/me/overtime">내 연장근무 신청</a>}
          </> : outside ? <>
            {m.admin && <a className="t-btn t-request-detail-back" href="/admin/requests?scope=OUTSIDE_WORK">사외 근무 현황</a>}
            {m.ownRequest && <a className="t-btn t-request-detail-back" href="/me/outside-work">내 사외 근무 신청</a>}
          </> : <a className="t-btn t-request-detail-back" href="/me/requests">내 신청 </a>}
```

    `CANCEL_OVERTIME` 안내 줄 아래에 `{r.kind === 'CANCEL_OUTSIDE_WORK' && r.status === 'PENDING' && <Notice>취소 결재 중에는 원래 승인한 사외 근무가 유효합니다.</Notice>}`를 더하고, 취소 양식 안내문을 `{overtime ? '예정 시작 전까지 …' : outside ? '승인된 사외 근무 기간 전체의 취소를 요청합니다. 이미 남긴 출퇴근 기록은 지우지 않습니다.' : '예정 시작 전 본인 요청만 …'}`로 바꾼다.
  - `EventTable`과 `FrozenClock`:

```tsx
function EventTable({ events, label, outside }: { events: ClockEvent[] | null; label: string; outside?: Record<string, string> }) {
  const kind = (event: ClockEvent) => [event.kind, outsideRecordLabel(outside?.[event.id])].filter(Boolean).join(' · ');
  const columns = [
    sheetColumn<ClockEvent>({ field: 'id', headerName: '사건 ID', minWidth: 200, pinned: 'left' }, event => event.id),
    sheetColumn<ClockEvent>({ field: 'kind', headerName: '종류', minWidth: 100, valueGetter: ({ data }) => data ? kind(data) : '' }, kind),
```

    (`occurredAt` 열과 반환은 그대로.) `FrozenClock({ clock: c, outside }: { clock: DaySnapshot; outside?: Record<string, string> })`로 받아 두 `EventTable`에 `outside={outside}`를 넘기고, `Result`의 `<FrozenClock clock={d.clock} />`를 `<FrozenClock clock={d.clock} outside={m.outsideEvents} />`로 바꾼다.
  - `AttendanceRecord`의 구분 열:

```tsx
  const kindLabel = (event: ClockEvent) => [eventName(event.kind), outsideRecordLabel(m.outsideEvents?.[event.id])].filter(Boolean).join(' · ');
  const columns = [
    sheetColumn<ClockEvent>({ field: 'kind', headerName: '구분', minWidth: 120, pinned: 'left', valueGetter: ({ data }) => data ? kindLabel(data) : '' }, kindLabel),
```

  - `clock/history`의 오늘 카드에서 버튼 `div` 다음(`</section>` 앞)에 안내를 더한다.

```tsx
            {clock.outsideWork && <p className="notice" role="status">
              오늘 {outsideWorkNames[clock.outsideWork.kind] ?? '사외 근무'}(사외 근무)으로 어디서나 출퇴근할 수 있습니다.</p>}
```

  `WorkspaceHome.tsx:59`의 403 문구를 `'사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.'`로 바꾼다. `RequestFormPage.tsx:8`의 `kinds`에 `OUTSIDE_WORK:'사외 근무',CANCEL_OUTSIDE_WORK:'사외 근무 취소'`를 더한다.

- [ ] **Step 6: 메뉴·라우팅** — `navigation.ts`:
  - `my-attendance`의 `item('overtime', …)` 다음에 `item('outside-work', '사외 근무 신청', '/me/outside-work', employee, 'outside-work/employee'),`
  - `company-status`의 `item('overtime-status', …)` 다음에 `item('admin-outside-work', '사외 근무 현황', '/admin/requests?scope=OUTSIDE_WORK', admin),`
  - `requestHref`: `return scope === 'LEAVE' || scope === 'CORRECTION' || scope === 'OUTSIDE_WORK' ? \`${path}?scope=${scope}\` : path;`
  - `request/detail` 분기:

```ts
    const overtime = request?.kind === 'OVERTIME' || request?.kind === 'CANCEL_OVERTIME';
    const outside = request?.kind === 'OUTSIDE_WORK' || request?.kind === 'CANCEL_OUTSIDE_WORK';
    href = ['/me/overtime', '/me/outside-work', '/admin/overtime', '/me/requests', '/me/attendance/follow-ups', '/approvals', '/approvals/completed', '/admin/requests', '/company/requests'].includes(sourcePath)
      ? source : mine ? (overtime ? '/me/overtime' : outside ? '/me/outside-work' : '/me/requests') : data.canDecide === true ? '/approvals' : data.admin === true
        ? overtime ? '/admin/overtime' : requestHref('/admin/requests', outside ? 'OUTSIDE_WORK' : request?.kind === 'ATTENDANCE_CORRECTION' ? 'CORRECTION' : 'LEAVE')
        : request?.status && request.status !== 'PENDING' ? '/approvals/completed' : '/approvals';
```

  `App.tsx`: `import { OutsideWorkPage } from './pages/OutsideWorkPage';`, 제목 표의 `'overtime/admin'` 다음에 `'outside-work/employee': '사외 근무 신청',`, `Content`의 `<OvertimePage {...props} />` 다음에 `<OutsideWorkPage {...props} />`.

- [ ] **Step 7: 통과 확인** — `cd frontend; npx vitest run; npm run build` → 전체 PASS(메뉴 수를 세는 다른 시험이 실패하면 새 항목 두 개만큼만 기대값을 고친다).

- [ ] **Step 8: 커밋** — `feat: add the outside work request page, clock notice and outside record markers`

---

### Task 6: 문서·전체 회귀·브라우저 확인 (컨트롤러가 수행)

**Files:**
- Modify: `README.md`(법정 연차 문단 다음), `docs/rules/workflow.md:17`, `docs/rules/calculation.md:18`, `docs/design/attendance-recording.md:8`
- Create: `docs/quality/outside-work-20261127.md`

- [ ] **Step 1: 문서** — 설계의 결정만 옮긴다.
  - `README.md`: 법정 연차 문단 다음에 "직원은 **내 업무 → 근태관리 → 사외 근무 신청**에서 외근·출장·재택을 미리 신청합니다. 최종 승인된 날에는 회사 허용망 밖에서도 출퇴근을 기록하고, 기록에는 '사외'와 근거 신청이 남습니다. 출장일은 출퇴근 기록이 없어도 소정근로를 인정합니다. 담당자는 **회사 현황 → 사외 근무 현황**에서 신청을 봅니다." 와 설계·결과 링크.
  - `docs/rules/workflow.md:17`: 연장근무 문장 뒤에 "사외 근무(외근·출장·재택) 신청과 취소(E01·E02)도 같은 결재 흐름을 쓴다. 시작일은 오늘 이후, 최대 31일이며, 같은 사원의 사외 근무·하루 휴가와 겹치면 거절한다." 와 설계 링크.
  - `docs/rules/calculation.md:18`: "연장근무 사전승인 분은 …" 뒤에 "승인된 출장일은 반차를 뺀 소정근로 구간과 기록 구간의 합을 실근로로 보고 지각·조퇴·결근을 판정하지 않는다(CALC-4). 외근·재택은 사무실 근무와 같다."
  - `docs/design/attendance-recording.md:8`: 허용망 문단 뒤에 "허용망 밖 기록은 그날 최종 승인되어 효력이 있는 사외 근무가 있을 때만 출처 `OUTSIDE`로 받고, 허용망 ID 대신 근거 신청을 남긴다. 접속 IP는 같은 방식으로 남긴다."
  - 커밋: `docs: describe outside work requests and off-network clock-in`

- [ ] **Step 2: 전체 회귀** — 새 테스트 DB에서 `mvn-test.ps1 verify`, `cd frontend; npx vitest run; npm run build`. 기대: [법정 연차 결과](../../quality/statutory-annual-leave-20261127.md)의 알려진 오류 13건 외 실패 0건.

- [ ] **Step 3: 브라우저 확인** (로컬 데모 `local,local-demo`, 앱 내장 브라우저, 합성 자료만)
  - **허용망 밖을 흉내 내는 방법**: 앱은 `server.address: 127.0.0.1`에만 묶이고 `forward-headers-strategy: none`이라 브라우저 요청의 원격 주소는 항상 `127.0.0.1`이다(`X-Forwarded-For`는 무시). 그래서 담당자가 **시스템 설정 → 허용 네트워크**에서 `127.0.0.1/32`를 등록하지 않거나 '종료'하고, 대신 문서용 대역 `198.51.100.0/24`만 등록하면 이 PC의 출퇴근이 '허용망 밖'이 된다. 허용망 안 경로를 볼 때는 `127.0.0.1/32`를 다시 등록한다(같은 CIDR 유효 중복은 거절되므로 종료 뒤 새로 등록).
  - 근무 기준: 근무시간코드 09:00~18:00·휴게 12:00~13:00, 근무조 월~금, 사원 배정 오늘부터.
  - 흐름
    1. 허용망 `198.51.100.0/24`만 둔 상태에서 직원이 출근 → "사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다."(출퇴근 화면 문제 페이지와 홈 위젯 모두).
    2. 직원 '사외 근무 신청'에서 출장·오늘~내일 제출 → 지난 날짜·32일·같은 기간 재신청 거절 문구 확인.
    3. 결재자 결재함에서 종류 '출장(사외 근무)'·기간·사유 확인 후 승인 → 알림.
    4. 직원 출퇴근 화면에 "오늘 출장(사외 근무)으로 어디서나 출퇴근할 수 있습니다." → 출근·퇴근 → 기록 구분 '출근 · 사외(출장)'.
    5. 직원 근로시간(오늘): 출장 인정으로 실근로 표시, 결근·지각 없음. 담당자 '사외 근무 현황'에서 신청 확인, 근태 집계에서 그날 계산 근거를 열어 원천 사건의 'IN · 사외(출장)' 확인.
    6. 직원이 상세에서 취소 신청 → 결재자 승인 → 허용망 밖 출근이 다시 거절되고 이미 남긴 기록은 그대로.
  - 모바일 390×844: 신청 화면·신청현황·출퇴근 화면 가로 넘침 없음, 신청 목록은 카드형.

- [ ] **Step 4: 결과 문서** — `docs/quality/outside-work-20261127.md`를 [법정 연차 결과](../../quality/statutory-annual-leave-20261127.md)와 같은 절(검증 환경, 회귀 결과, 새 테스트 표, 코드 검토에서 고친 점, 브라우저 확인, 남은 점)로 쓴다. '남은 점'에 설계 §9 범위 밖 항목, 이 계획의 결정 14(대표 화면 범위 없음)와 15(기간 조회·홈 문구), 브라우저에서 지난 출장일(기록 없는 날의 결근 없음)은 통합 시험으로만 확인한 점을 적는다. 커밋: `docs: record outside work verification`
