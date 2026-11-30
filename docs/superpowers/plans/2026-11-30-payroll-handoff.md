# 급여 인계 구현 계획

목표는 근태 마감본과 퇴사 정산 영수증의 월별 인계, 급여 전용 조회, 버전별 수신 확인을 연결하는 것이다. 승인된 [설계안](../specs/2026-11-30-payroll-handoff-design.md)의 기존 원본 참조를 사용한다. Java·MyBatis·Flyway·React의 기존 경계를 따른다.

## 연결 계약

- V50은 `PAYROLL_REVIEWER`와 `payroll_handoff`, `payroll_handoff_exit`, `payroll_handoff_ack`를 추가한다. 복합 키·FORCE RLS와 앱 SELECT/INSERT 제약은 설계안과 같다.
- GET 화면은 기존 WorkLog 페이지 응답을 사용한다. `payroll/admin-handoffs`의 `payrollPreview`에는 `month, companyName, closureId, closureVersion, closedAt, exitExpected, exitReady, blockers, previewToken, history`가 있다. 차단 항목에는 `code, message, employeeNo, employeeName`이 있다. 사원 필드는 회사 단위 차단에서 비어 있다.
- `payroll/handoffs`의 `payrollList`는 `month, status, page, hasNext, rows`이다. `payroll/handoff-detail`의 `payrollDetail`에는 `companyName, handoff, canAcknowledge, attendance, exits`가 있다.
- 공통 인계 요약은 `id, month, revision, closureId, closureVersion, closedAt, publishedBy, publisherName, publishedAt, employeeCount, exitCount, status, receipt`이다. 상태는 `WAITING, RECEIVED, STALE, SUPERSEDED`다. 수신 기록은 `receivedBy, receiverName, receivedAt, revision`이다.
- 근태 행은 월 마감 행의 사원 식별자·당시 사번/성명/소속·급여 수량을 제공한다. 퇴사 행은 `employeeId, employeeNo, employeeName, leftOn, settlementId, settledAt, settlementDays, buckets`를 제공한다. 묶음의 필드는 `entitlementYear, usableFrom, usableTo, openingDays, grantDays, carryDays, usedDays, restoredDays, adjustmentDays, expireDays, balanceDays, settlementDays`다.
- GET 경로는 설계안과 같다. 화면은 Accept `application/vnd.worklog.page+json`으로도 읽을 수 있다. POST는 `application/json`을 사용한다. 발행 성공 응답은 `id, month, revision, closureId, closureVersion`, 수신 성공 응답은 공통 수신 기록이다.
- 발행·수신·합본 Excel API의 업무 오류는 `application/json`의 최상위 `message`로 안내한다. 보안 필터가 권한이나 CSRF 검사에서 반환하는 403에도 같은 형식과 `Cache-Control: no-store`를 적용한다. 목록·상세·준비 화면은 기존 WorkLog 페이지 응답 형식을 사용한다.

## 작업 단위

- [x] HTTP·PostgreSQL 통합 테스트를 먼저 작성한다. 역할 회수, 이전 버전 재전송, 재마감, 이중 수신에서 각각 실패를 확인한다.
- [x] 역할 부여·회수·탐색·공개 데모 차단을 연결한다. 변경에는 기존 계정 버전, 감사와 현재 역할 검사를 사용한다.
- [x] V50과 발행·조회·합본 Excel·수신을 구현한다. 권한과 현재 원본을 독점 잠금에서 확인하고 명령 재시도와 기존 수신을 구별한다.
- [x] 이미 발행한 달의 퇴사자 집합 변경을 직렬화한다. 마감 재개 감사에 당시 인계 참조를 남긴다.
- [x] 담당자의 발행 화면과 급여팀 인계함·상세를 연결한다. 인계 버전, 최신 상태, 사원 기준 대조와 수신 확인을 표시한다.
- [x] 신규 테스트와 관련 회귀 테스트, 프런트엔드 타입·빌드, PC·모바일 화면을 확인하고 실제 검증 범위를 기록한다. [실행 결과](../../quality/payroll-handoff-implementation-20261130.md)
