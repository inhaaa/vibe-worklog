# 조직관리 통합 검증 결과 (2026-12-02)

[설계](../superpowers/specs/2026-12-02-organization-tree-management-design.md) · [계획](../superpowers/plans/2026-12-02-organization-tree-management.md)

## 이번 작업에서 바뀐 것

- **메뉴**: 조직관리 묶음에 계층 아이콘을 붙였다. 조직관리 묶음은 법인관리·조직관리·직무관리(담당자)와 조직도(대표)로 구성한다. 결재 설정에는 결재 단위를 추가했다. 조직장 배정 메뉴 항목은 없앴다.
- **조직관리 화면**: 한 화면에 조직도 시트(들여쓰기·연결선·펼침/접힘·검색)와 선택 조직 상세(기본정보, 조직장, 조직원)를 둔다. 조직장 칸은 이름만 쓰고 없으면 비워 둔다. 결재 단위 열은 없앴다.
- **조직 일괄 저장**: `sortOrder`와 `parentClientRowId`를 받는다. 저장 전 새 상위 아래의 새 하위를 한 번에 저장한다. 결재 단위를 보내지 않으면 기존 값을 유지한다.
- **직무관리·법인관리**: 직무 시트와 대표 법인 폼을 추가했다. 인사기본 탭과 인사정보 등록의 직무 칸은 사용 중인 직무명 선택 상자로 바꿨다.
- **DB**: Flyway V51에서 `organization.sort_order`, `tna.job`, `tna.legal_entity`를 추가했다(FORCE RLS, 최소 권한).

## 실행한 검증

| 범위 | 명령 | 결과 |
| --- | --- | --- |
| 프런트 전체 | `npm --prefix frontend test` | 81개 파일, 935건 통과. 전체 실행 부하에서만 시간 초과가 나던 테스트 2건(직무 행 추가 직후 편집, 상위 조직 이동)을 안정화한 뒤 반복 실행으로 확인 |
| 프런트 빌드 | `npm --prefix frontend run build` | 성공(기존 chunk 크기 경고만 있음) |
| Java 단위 | `mvnw verify -Dtest=*Test` | 62개 클래스, 357건 통과(실패·오류·건너뜀 0) |
| PostgreSQL 통합 | `mvnw verify -Dit.test=…` 15개 클래스 | 212건 통과(실패·오류·건너뜀 0). OrgBulkWebIT, OrganizationWebIT, OrganizationHeadWebIT, OrganizationServiceIT, MigrationRunnerIT, DatabaseFoundationIT, UuidMappingIT, WorkspaceShellWebIT, JobWebIT, LegalEntityWebIT, EmployeePersonnelIT, AdminPersonnelWriteIT, PublicDemoSecurityIT, ApprovalRouteWorkflowIT, EmployeeWorkspaceWebIT |

통합 테스트는 `DatabaseFixture`가 띄운 전용 Testcontainers PostgreSQL에서 실행했다. 기존 로컬 DB 컨테이너는 건드리지 않았다.

## 브라우저 확인

`kr.tna.OrganizationWorkspaceBrowser`로 전용 DB에 합성 회사(조직 8개, 사원 3명, 조직장 1명)를 만든 뒤 loopback 포트에서 앱을 띄웠다. 처음 확인은 일반 로그인으로 했고, 이후 실행기는 `local,local-demo` 프로필의 데모 회사에 같은 자료를 넣어 로그인 입력 없이 'WorkLog 시작하기'로 들어간다. 내장 브라우저로 PC 화면 1600px·1000px에서 다음을 확인했다.

- **메뉴·조직도**: 조직관리 묶음의 아이콘과 하위 메뉴(법인관리·조직관리·직무관리)가 보인다. 조직도 시트에 들여쓰기·연결선·펼침이 나오고, 조직장이 없는 칸은 비어 있다.
- **조직 편집**: 인사팀을 선택하면 상세에 경로, 하위·인원, 상위 조직 후보(자기 제외)가 나온다. 인사팀 아래 '채용파트', 그 아래 '채용1파트'를 저장 전 상태로 이어 추가하고 연구소를 생산본부 아래로 옮긴 뒤 한 번에 저장했다. 저장 결과로 코드 20260009·20260010이 발급되고 계층과 선택 조직이 유지됐다.
- **조직장**: 상세의 조직장 탭에서 인사팀 조직장 지정 → 미리보기 → 저장을 거쳐 조직관리 화면으로 돌아왔고, 시트 조직장 칸이 바로 갱신됐다. 시트에 저장하지 않은 변경이 있을 때는 조직장 동작이 막혔다.
- **결재 단위·직무·법인**: 결재 단위 화면은 같은 계층과 결재 단위 열을 보여 준다. 직무 HR01 '인사기획'을 저장했다. 법인은 사업자등록번호 `1234567890`이 `123-45-67890`으로 저장됐다.
- **확인 중 고친 것**: 연결선이 행 높이를 다 채우지 못해 끊겨 보이던 문제, 시트 공통 버튼 스타일이 펼침 버튼을 덮어쓰던 문제, 열 최소 너비로 생기던 가로 스크롤.

## 하지 않은 검증과 남은 점

- 전체 통합 테스트(모든 `*IT`), 390px 모바일 화면, 공개 데모 배포는 실행하지 않았다.
- 원격 Push와 main 병합은 하지 않았다(로컬 커밋만 있음).
- 조직관리 화면이 50행 페이지 목록을 쓰지 않으면서 `OrganizationService.list`는 운영 코드에서 쓰이지 않는다. 테넌트 범위 검색을 확인하는 `OrganizationServiceIT`가 이 메서드를 쓰므로 남겨 두었다.
- 사이드 메뉴의 휴가관리 묶음에도 아이콘이 없다. 이번 요청 범위가 아니어서 바꾸지 않았다.
