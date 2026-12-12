# WorkLog

**출퇴근 기록에서 월말 근태 검토까지 이어지는 근태관리 시스템**

WorkLog는 고정 근무를 운영하는 국내 중소기업을 위한 멀티테넌트 웹 애플리케이션입니다. 직원의 출퇴근과 연차·정정 신청, 승인자의 결재, 근태 담당자의 집계를 한곳에서 연결합니다.

[**공개 데모 열기**](https://worklog.inhaaa.com/demo) · [실제 화면](#화면-둘러보기) · [기술 스택](#기술-스택) · [로컬 실행](#로컬-실행)

![WorkLog 차콜 테마 홈. 예정 근무, 연차 잔여, 출퇴근 버튼과 조직 근태 현황이 보인다.](docs/screenshots/worklog-dashboard.jpg)

## 프로젝트 개요

- **개발 형태** 2026년 10월 23일 시작한 1인 포트폴리오 프로젝트
- **현재 단계** 핵심 MVP 구현과 로컬 품질 검증, 가상 데이터 공개 데모

| 역할 | 주요 기능 |
| --- | --- |
| 직원 | 허용된 네트워크에서 출퇴근을 기록하고, 일정·근로시간·연차 잔여를 조회합니다. 종일 연차와 근태 정정을 신청하고 처리 상태를 확인합니다. |
| 승인자 | 담당 신청의 사유·대상 기간·정정 전후를 확인해 승인 또는 반려합니다. |
| 근태 담당자 | 조직·사원·권한·결재선을 관리하고, 적용일 기준으로 고정 근무 일정과 휴일·허용 IP·기초 연차 잔여를 설정합니다. 일·주·월 집계를 검토하고 Excel로 내려받습니다. |
| 대표 | 회사 근무현황을 조회합니다. 결재는 승인자 권한과 대상 배정이 있는 경우에 처리합니다. |

핵심 MVP는 당일 시작·종료하는 하루 한 근무 구간, 허용 IP 출퇴근, 종일 연차, 1단계 결재를 지원합니다. 실제 사업장 파일럿과 상용 운영 검증은 남아 있습니다. [제품 요구사항](docs/prd.md) · [출퇴근 설계](docs/design/attendance-recording.md) · [고정 근무 설계](docs/design/fixed-schedule.md) · [연도별 신청 설계](docs/design/annual-requests.md)

## WorkLog의 차별점

1. **집계에서 근로시간 계산 근거를 확인합니다.** 퇴근 누락을 정정하면 원천 기록에 승인된 정정 내역을 연결합니다. 실제 발생 시각과 서울 기준 근무일을 구분하고, 집계에 사용한 출퇴근·휴게·일정과 정책 버전을 남깁니다. 휴게 미확인이나 정정 대기 건은 확인 대상으로 표시하며, 검토용 Excel에는 생성 시점의 결과를 고정합니다. [계산 엔진](docs/design/worktime-engine.md) · [근로시간 집계·Excel·감사](docs/design/worktime-results.md)
2. **결재 경로와 연차 잔여를 함께 추적합니다.** 신청 당시의 결재 경로를 남기고 자기 승인을 차단합니다. 연차는 승인할 때 현재 잔여를 다시 확인해 원장에 차감을 기록하고, 취소가 승인되면 복원합니다. 결재 상태와 원장 기록을 한 트랜잭션에서 갱신해 동시 승인이나 재시도 시 중복 차감을 막습니다. [결재선 설계](docs/design/approval-routes.md) · [연차 원장과 정정](docs/design/leave-workflow.md)
3. **로그인 계정의 소속과 권한으로 회사별 데이터 접근을 제한합니다.** 업무 SQL의 `tenant_id` 조건과 PostgreSQL 행 수준 보안(RLS)을 함께 적용하고 업무·인증·마이그레이션 DB 권한을 분리합니다. [보안 설계](docs/design/security.md) · [테넌트 격리 검증](docs/quality/phase6-report.md)

## 화면 둘러보기

첫 화면의 시계와 달력은 서울 시각과 이번 주 평일을 보여줍니다. 달력을 누르면 예시 근무·휴가 표시가 다시 그려집니다. **WorkLog 시작하기**를 누르면 가상 근태 담당자 계정으로 입장합니다. 네 화면은 2026년 12월 9일 공개 데모의 차콜 테마에서 캡처했습니다. 여러 방문자가 공유하는 가상 자료이므로 실제 개인정보는 입력하지 마세요. [데모 진입·계정 전환 검증](docs/design/worklog-landing.md)

**근태 운영 → 회사 현황 → [월 근태·근무 집계](https://worklog.inhaaa.com/admin/attendance)**를 열면 지난달의 마감 상태와 처리 이력을 바로 확인할 수 있습니다. 업무 시트는 메뉴에 맞는 기간으로 처음 조회하며 시작일과 종료일, 사번과 이름을 각각 별도 열에 표시합니다. [업무 시트와 최초 조회 기준](docs/design/sheet-standard.md)

**근태 운영 → 회사 현황 → 회사 근무현황**에서 대상 사원을 선택하면 아래에 일별 현황이 표시됩니다. 퇴근 누락은 근무일 범위로, 주 52시간은 상태별로 조회합니다. 12월 7일 주에는 `20260001`이 52시간 도달, `20260002`가 55시간 근무로 기준을 초과한 사례입니다.

기본 담당자 `20260004`는 **일근무관리**에서 정정을 요청하고 별도 승인자가 심사합니다. 실제 휴게를 입력할 때는 실제 근로도 함께 확인합니다. 마감된 달에는 정정 신청 대신 마감 안내가 표시됩니다.

### 인사기본

**인사관리 → 사원 → 인사기본**에서 사원의 소속, 직급, 재직 상태와 입사 정보를 확인합니다. 탭에서 발령 이력 등 상세 인사정보를 볼 수 있습니다.

**조직관리**에서는 시작일별로 조직도를 관리하고 조직장과 조직원을 확인합니다. 조직장 배정 기간은 시작일과 종료일을 나눠 시트에 입력합니다. [조직관리 설계](docs/superpowers/specs/2026-12-02-organization-tree-management-design.md) · [조직도 버전 설계](docs/superpowers/specs/2026-12-03-organization-chart-versions-design.md)

![WorkLog 인사기본 화면. 가상 사원의 소속·직급·재직 상태와 기본사항 탭이 표시된다.](docs/screenshots/worklog-personnel.jpg)

### 근태캘린더

**내 업무 → 근태관리 → 근태캘린더**에서 날짜별 예정 근무와 승인 휴가, 주간 예정 시간을 조회합니다. 화면은 2026년 11월 가상 근무 자료입니다.

![WorkLog 2026년 11월 근태캘린더. 날짜별 근무·휴가와 선택한 주의 근무 요약이 표시된다.](docs/screenshots/worklog-attendance-calendar.jpg)

### 근태/근무 신청 · 휴가 신청 이력

**근태/근무 신청**에서 **휴가**를 선택하면 연차 발생·사용·잔여 일수와 휴가 신청별 기간 및 결재 상태를 함께 확인할 수 있습니다.

![WorkLog 휴가 신청 이력. 휴가가 선택되어 있고 연차 현황과 승인된 종일 연차 한 건이 표시된다.](docs/screenshots/worklog-leave-history.jpg)

## 기술 스택

| 영역 | 기술 | 적용 |
| --- | --- | --- |
| 프런트엔드 | React 19.3.1 · TypeScript 6.0.3 · Vite 8.3.5 | 역할별 업무 화면, 신청·결재 시트와 캘린더 |
| 백엔드 | Java 25 · Spring Boot 4.1.2 · Spring Security | 인증·인가, 근태 규칙과 업무 트랜잭션 |
| 데이터 | PostgreSQL 18.6 · MyBatis · Flyway | 업무 SQL, 테넌트 격리, 별도 스키마 마이그레이션 |
| 빌드·검증 | Maven Wrapper · JUnit · Testcontainers · Vitest | 계산 회귀, PostgreSQL 통합 테스트, 화면 테스트 |
| 실행·배포 | Docker Compose · Linux VPS · Caddy | 로컬 실행 환경과 공개 데모 HTTPS |

### 아키텍처

1인 운영에서 배포 단위를 줄이기 위해 React 빌드 결과를 Spring Boot JAR에 포함하는 **모듈형 모놀리스**를 선택했습니다. 조직·권한, 출퇴근, 신청·결재, 집계는 앱 안에서 역할을 나누고 업무 규칙과 트랜잭션은 Java 서비스에 둡니다. [아키텍처](docs/design/architecture.md) · [React 전환 ADR](docs/adr/0003-react-frontend.md)

```mermaid
flowchart LR
    Browser["PC·모바일 브라우저"] -->|HTTPS| Caddy["Caddy"]
    Caddy --> App["Spring Boot<br/>React 화면 · Java 업무 API"]
    App -->|MyBatis| DB[("PostgreSQL<br/>테넌트 데이터 · RLS")]
    Flyway["Flyway<br/>별도 마이그레이션"] --> DB
```

## 개발 과정과 검증

요구사항과 업무 규칙을 정하고 스키마·HTTP 계약을 먼저 문서화했습니다(SDD). 자정 통과, 휴게 미확인, 동시 승인과 회사 간 접근 차단은 테스트로 기대 결과를 정의한 뒤 구현했습니다(TDD). Claude Code와 Codex를 설계 검토·구현·테스트에 활용하고, 개발자가 업무 규칙과 권한을 결정하고 결과를 검토했습니다. [킥오프](docs/kickoff.md) · [MVP 구현 이력](docs/superpowers/plans/2026-10-24-mvp-continuation.md)

| 검증 사례 | 결과 |
| --- | --- |
| **퇴근 누락 정정과 월 마감** · 2026.12.13 | 격리 환경에서 09시부터 18시까지 실제 휴게 30분을 반영해 승인·재집계 후 마감 Excel의 실근로 **8시간 30분**을 확인했습니다. 공개 데모에서는 105명의 8자리 사번과 마감 월 정정 차단을 확인했습니다. [근태 운영과 사번 전환](docs/quality/attendance-operations-deploy-20261213.md) · [정정과 마감 검증](docs/quality/correction-month-close-20261213.md) |
| **업무 시트와 11월 마감** · 2026.12.13 | 가상 사원 **105명**의 11월 근무일 합계 **2,204일**을 확인하고 11월을 마감했습니다. 12월은 열어 두었습니다. [공개 배포와 검증](docs/quality/sheet-standard-20261212.md) |
| **홈과 주간 근로시간** · 2026.12.12 | 홈에서 내 조직의 근태를 조회하고 12월 7일 주의 52시간 도달·초과 사례를 확인했습니다. [홈 화면 배포](docs/quality/public-home-redesign-deploy-20261209.md) · [주간 근무 예시 검증](docs/quality/public-home-weekly-20261212.md) |
| **공개 데모에서 실제 결재** · 2026.11.03 | 가상 직원의 1일 연차 신청 후 대기 중 잔여는 **12일**, 별도 계정이 승인한 후 **11일**이었습니다. [공개 결재 검증](docs/quality/public-approval-workspace-deploy-20261103.md) |
| **데이터 격리와 동시 처리** · 2026.10.25 | 로컬 PostgreSQL에서 회사 간 접근 차단, 커넥션 재사용 시 격리, 중복 요청·동시 승인, 합성 데이터 논리 복원을 확인했습니다. [로컬 품질 검증](docs/quality/phase6-report.md) |
| **로컬 혼합 부하** · 2026.10.27 | 합성 3개 회사 × 300명, 18개 세션에서 33분간 **15,471건**을 처리했습니다. 예상 밖 오류와 업무 검증 실패는 **0건**, 응답시간 p95는 **약 253ms**였습니다. [측정 조건과 결과](docs/quality/no-xml-soak.md) |
| **데모 진입과 계정 전환** · 2026.11.09 | 공개 데모의 PC·모바일 화면에서 담당자 입장, 승인자 전환, 담당자 복귀를 확인했습니다. [공개 화면 검증](docs/design/worklog-landing.md) |

## 로컬 실행

Docker와 Docker Compose를 준비합니다. `.env.example`을 참고해 로컬 `.env` 파일에 전용 값을 설정합니다. [비밀값 설정 안내](docs/development/local.md#비밀값-설정)

```powershell
docker compose up --build -d
docker compose ps -a
```

기동 후 [로컬 WorkLog](http://127.0.0.1:18080/)를 엽니다. 처음 실행했을 때는 가상 계정을 별도로 준비해야 합니다. Windows 빌드·통합 테스트는 JDK 25, Node.js 22.12 이상과 Docker에서 실행합니다. [로컬 개발·데모 데이터 준비](docs/development/local.md)

```powershell
.\mvnw.cmd -B verify
npm --prefix frontend ci
npm --prefix frontend test
```

## 관련 문서

- **제품과 업무 규칙** · [PRD](docs/prd.md), [시장 조사](docs/research/market.md), [신청·결재 규칙](docs/rules/workflow.md), [근로시간 계산 규칙](docs/rules/calculation.md)
- **설계와 기술 결정** · [조직·사원 관리](docs/design/org-management.md), [공통코드·근태코드](docs/design/code-management.md), [데이터 모델](docs/design/data-model.md), [ADR 목록](docs/adr/)
- **실행과 배포** · [로컬 개발 안내](docs/development/local.md), [React 전환 검증](docs/quality/react-migration.md), [공개 데모 변경 기록](docs/development/worklog-public-updates.md)
- **기여 도구와 자산** · [AI 작업 지침](AGENTS.md), [제3자 라이선스 고지](THIRD_PARTY_NOTICES.md)
