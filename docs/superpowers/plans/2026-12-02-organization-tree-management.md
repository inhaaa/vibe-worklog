# WorkLog 조직관리 통합 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**목표**: 조직도 계층 시트와 선택 조직 상세를 한 화면으로 합친다. 이어서 결재 단위 화면과 직무관리·법인관리를 추가한다. [승인된 설계](../specs/2026-12-02-organization-tree-management-design.md)

**구조**: 기존 Spring MVC `ModelAndView` 화면 계약, `OrgCommands` 감사·명령 멱등성, React `WorklogSheet`(AG Grid Community)를 재사용한다. 트리 데이터는 AG Grid Enterprise 기능이므로 쓰지 않는다. 대신 계층 정렬·연결선 계산을 순수 함수(`organizationTree.ts`)로 분리해 시트 셀에서 그린다.

**기술**: Java 25, Spring Boot, MyBatis, Flyway, PostgreSQL RLS, React 19, AG Grid Community 36.2, Vitest.

## 공통 명령

```powershell
npm --prefix frontend test -- <파일 또는 이름>
npm --prefix frontend run build
$env:JAVA_HOME="$HOME\.jdks\jdk-25.0.5.1+2"; .\mvnw.cmd -q -Dtest=<클래스> test
$env:JAVA_HOME="$HOME\.jdks\jdk-25.0.5.1+2"; .\mvnw.cmd -q -Dit.test=<클래스> -Dtest=none -DfailIfNoTests=false verify
```

통합 테스트는 `DatabaseFixture`가 띄우는 전용 Testcontainers PostgreSQL을 쓴다. 기존 컨테이너(`worklog-organization-local-db`, `vibe-attendance-compact-ui-db-1`)는 건드리지 않는다.

## 파일 구성

| 파일 | 책임 |
| --- | --- |
| `src/main/resources/db/migration/V51__organization_tree_jobs_legal_entity.sql` | 조직 순서 열, 직무·법인 테이블, RLS·권한 |
| `src/main/java/kr/tna/org/OrgData.java`, `OrganizationAdminMapper.java`, `BulkData.java`, `OrgBulkController.java`, `OrgBulkService.java` | 조직 `sortOrder`, `parentClientRowId`, `view` 복귀 |
| `src/main/java/kr/tna/org/OrgAdminController.java`, `OrganizationHeadController.java` | 조직관리·상세 패널·결재 단위 화면 모델, 조직장 명령 복귀 |
| `src/main/java/kr/tna/org/Job*.java` (신규) | 직무 조회·일괄 저장 |
| `src/main/java/kr/tna/org/LegalEntity*.java` (신규) | 대표 법인 조회·저장 |
| `frontend/src/pages/organizationTree.ts` (신규) | 계층 정렬·연결선·검색·후보 계산 순수 함수 |
| `frontend/src/pages/OrganizationWorkspace.tsx`, `.css` (신규) | 조직관리 화면(조직도 시트, 상세 패널), 결재 단위 화면 |
| `frontend/src/pages/OrgSheetPages.tsx` | 조직 분기 제거(사원 일괄관리·조직장·조직도 읽기는 유지) |
| `frontend/src/pages/CodePages.tsx` | 직무관리 시트(`CodeSheet` 재사용) |
| `frontend/src/pages/LegalEntityPage.tsx` (신규) | 법인관리 폼 |
| `frontend/src/pages/PersonnelTabEditor.tsx`, `PersonnelPage.tsx` | 직무 선택 상자 |
| `frontend/src/navigation.ts`, `components/WorkspaceNavigation.tsx`, `App.tsx` | 메뉴·아이콘·화면 제목·렌더링 |
| `SecurityConfiguration.java`, `ReactPageViewResolver.java` | 새 주소 권한, 화면 모델 허용 목록 |

## Task 1: 공통 기반(직접 수행)

**Files:** V51 마이그레이션, `OrgData.Organization`(`sortOrder`), `OrganizationAdminMapper`(SELECT·INSERT·UPDATE에 `sort_order`), `SecurityConfiguration`(`/admin/legal-entity`, `/admin/jobs/**`, `/admin/approval-units`를 담당자 권한에 추가), `ReactPageViewResolver`(`org/organizations` 속성 갱신, `org/organization-panel`, `org/approval-units`, `org/jobs`, `org/legal-entity`), `navigation.ts`, `WorkspaceNavigation.tsx`, `App.tsx`(제목), `navigation.test.ts`, `MigrationRunnerIT`.

- [ ] `navigation.test.ts`에 실패 테스트를 먼저 추가한다. 조직관리 묶음은 담당자에게 `법인관리, 조직관리, 직무관리`를, 대표에게 `조직도`만 보인다. 결재 설정에 `결재 단위`가 있다. `org/organization-heads` 화면은 조직관리 항목으로 표시한다. 모든 묶음에 아이콘 경로가 있다.
- [ ] 메뉴·아이콘을 구현한다. 아이콘 경로는 `M9 3h6v5H9z M3 16h6v5H3z M15 16h6v5h-6z M12 8v4 M6 16v-4h12v4`다.
- [ ] V51을 작성한다. `organization.sort_order`, `tna.job`, `tna.legal_entity`, FORCE RLS `tenant_isolation`, `REVOKE ALL FROM PUBLIC`, 최소 GRANT를 넣는다. `MigrationRunnerIT`의 최신 버전 기대값을 51로 올린다.
- [ ] `OrgData.Organization`에 `int sortOrder`를 추가한다. 기존 6·7인자 생성자는 `sortOrder=0`으로 유지한다. 매퍼 SQL에 `sort_order`를 넣는다.
- [ ] `npm --prefix frontend test -- navigation`과 Java 컴파일(`.\mvnw.cmd -q -DskipTests compile`)로 확인한 뒤 커밋한다.

## Task 2: 조직 일괄 저장(직접 수행)

**Files:** `BulkData.OrganizationRow`(`sortOrder`, `parentClientRowId`), `OrgBulkController`(필드·`view` 파라미터·복귀 경로), `OrgBulkService`, `src/test/java/kr/tna/OrgBulkWebIT.java`.

- [ ] IT를 먼저 추가한다.
  - 새 상위(CREATE)와 그 아래 새 하위(`parentClientRowId`)를 한 요청으로 저장하면 하위의 `parent_id`가 새 상위다. 요청에서 하위 행이 상위보다 앞에 와도 성공한다.
  - `parentId`와 `parentClientRowId`를 함께 보내거나 UPDATE 행·없는 행을 가리키면 422(`field=parentId`)다.
  - `sortOrder` 1000000이나 -1은 422, 7은 저장된다. 생략하면 기존값을 유지한다.
  - `approvalUnit`을 생략한 UPDATE는 기존 결재 단위를 보존한다.
  - `view=approval-units`로 저장하면 `/admin/approval-units?saved`로 303 응답한다.
- [ ] 서비스를 구현한다. CREATE 행 ID를 먼저 배정해 `clientRowId→UUID`로 보관하고 부모를 해석한다. 검증은 기존 `validateOrganizations`를 쓴다. 쓰기는 CREATE를 최종 깊이 오름차순으로 INSERT한 뒤 나머지를 요청 순서대로 UPDATE한다. 감사 `BulkData.Change`와 생성 결과 조회는 유지한다.
- [ ] IT 통과 후 커밋한다.

## Task 3: 조직관리·상세·결재 단위 화면 모델(직접 수행)

**Files:** `OrgAdminController`, `OrganizationHeadController`, `OrganizationHeadService`(필요 시 소속 사원 조회 재사용), `src/test/java/kr/tna/OrganizationWebIT.java`, `OrganizationHeadWebIT.java`.

- [ ] IT를 먼저 추가한다.
  - `GET /admin/organizations`의 `organizationSheet.rows`는 50개 제한 없이 전체 조직(비활성 포함)이다. `organizationPanel`은 선택 조직의 조직장 데이터와 소속 사원이다.
  - `GET /admin/organizations/{id}/panel`은 다른 고객사 조직 ID에 404다.
  - 조직장 명령을 `view=organizations`로 저장하면 `/admin/organizations?organizationId=…&headSaved=true`로 이동한다. 미리보기는 `org/organizations` 화면에 `headPreview`를 담는다.
  - `GET /admin/approval-units`는 전체 조직과 결재 단위를 준다.
- [ ] 구현한다. 페이지 빌더 `organizationWorkspace(actor, selectedId, draft)`를 한 곳에 두고 bulk 실패 경로와 조직장 명령 경로가 같이 쓴다.
- [ ] 커밋한다.

## Task 4: 계층 계산 순수 함수(직접 수행)

**Files:** `frontend/src/pages/organizationTree.ts`, `organizationTree.test.ts`.

```ts
export interface TreeInput { key: string; parentKey: string | null; name: string; code: string; sortOrder: number; active: boolean }
export interface TreeLine<T> { item: T; depth: number; guides: boolean[]; last: boolean; hasChildren: boolean; path: string[] }
export function buildTree<T extends TreeInput>(items: T[]): TreeLine<T>[];            // 깊이 우선, 형제 sortOrder→code, 고아·순환은 최상위
export function visibleLines<T extends TreeInput>(lines: TreeLine<T>[], options: { collapsed: ReadonlySet<string>; query: string; includeInactive: boolean; pinned: ReadonlySet<string> }): TreeLine<T>[];
export function descendantKeys<T extends TreeInput>(items: T[], key: string): Set<string>;
export function parentCandidates<T extends TreeInput>(items: T[], key: string): T[];  // 자기·하위·비활성 제외
export function nextSortOrder<T extends TreeInput>(items: T[], parentKey: string | null): number;
```

- [ ] 테스트를 먼저 쓴다.
  - 계층 순서와 `guides`·`last`(├/└·│ 판단)를 확인한다.
  - 접힘은 하위를 숨긴다. 검색은 일치 항목과 조상을 보이며 접힘을 무시한다.
  - 비활성 숨김은 하위까지 숨긴다. `pinned`(변경 행)는 항상 보인다.
  - 상위 후보는 자기·하위·비활성을 제외한다. `nextSortOrder`를 확인한다.
- [ ] 구현하고 통과시킨 뒤 커밋한다.

## Task 5: 조직관리 화면(직접 수행)

**Files:** `OrganizationWorkspace.tsx`·`.css`, `OrganizationWorkspace.test.tsx`, `OrgSheetPages.tsx`(조직 분기 제거, `org/organizations`·`org/approval-units`는 새 컴포넌트로 위임), `OrgSheetPages.test.tsx`(조직 시트 기대값 이동).

- [ ] 테스트를 먼저 쓴다.
  - 연결선·들여쓰기 렌더링, 조직장 빈칸(‘미배정’ 문구 없음), 결재 단위 열 없음을 확인한다.
  - 하위 조직 추가 → 이름 입력 → 저장 폼 `rows`에 `parentClientRowId`가 있고 `approvalUnit`은 없다.
  - 상위 변경 선택 상자의 후보 제외와 시트 위치 이동을 확인한다.
  - 저장 전 행을 비활성화하면 새 하위도 사라진다.
  - 미저장 변경이 있으면 조직장 동작을 막는다. 409·422 재렌더에서 편집 행·오류를 보존한다.
- [ ] 구현한다.
  - 행 선택은 `onRowClicked`·키보드 포커스로 한다. 패널은 `fetchPage('/admin/organizations/{id}/panel')`로 받는다.
  - 조직장 탭은 `OrganizationHeadChart`를 재사용하고 hidden `view=organizations`를 넣는다(선택 prop).
  - 조직원 탭은 최대 50명과 일괄관리 링크를 둔다.
- [ ] 결재 단위 화면을 같은 파일에서 구현한다. 트리 이름은 읽기 전용이고 결재 단위만 선택 상자이며, `view=approval-units`로 저장한다. 테스트는 `OrganizationWorkspace.test.tsx`에 둔다.
- [ ] `npm --prefix frontend test`, `npm --prefix frontend run build` 통과 후 커밋한다.

## Task 6: 직무관리(서브 에이전트, 별도 작업 공간)

**Files:** `src/main/java/kr/tna/org/JobController.java`·`JobService.java`·`JobMapper.java`·`JobData.java`(신규), `src/test/java/kr/tna/JobWebIT.java`(신규), `CodePages.tsx`(`org/jobs` 분기 + `CodeSheet` 재사용), `CodePages.test.tsx` 또는 신규 테스트, `PersonnelTabEditor.tsx`·`PersonnelPage.tsx`(직무 선택 상자), 인사 화면 모델에 `jobOptions`(활성 직무명 목록)를 넣는 컨트롤러·서비스, `App.tsx`는 필요할 때만.

- [ ] IT를 먼저 쓴다.
  - 생성·수정·비활성화와 고객사 내 코드 중복(422 `field=code`), 코드 변경 불가(422)를 확인한다.
  - 다른 고객사 직무가 보이지 않는다(RLS). 같은 `commandId` 재전송은 멱등이다.
  - 인사 화면 모델에 활성 직무명만 순서대로 들어간다.
- [ ] `CodeManagementService.saveGroups`·`CodeController.groups`의 패턴을 그대로 따른다. 필드는 `code, name, sortOrder, active`, 감사 동작은 `JOB_BULK`, 대상 `JOB`이다. 화면은 `GET /admin/jobs?q=&page=`(50행 페이지)다.
- [ ] 프런트 테스트를 쓴다. 직무 시트의 열과 저장 `rows` 필드를 확인한다. 인사기본 탭 직무 칸은 선택 상자이며, 현재값이 목록에 없을 때 '현재값' 옵션이 선택돼 있다.
- [ ] 전체 프런트 테스트·빌드와 직무 IT 통과 후 커밋한다.

## Task 7: 법인관리(서브 에이전트, 별도 작업 공간)

**Files:** `src/main/java/kr/tna/org/LegalEntityController.java`·`LegalEntityService.java`·`LegalEntityMapper.java`(신규), `src/test/java/kr/tna/LegalEntityWebIT.java`(신규), `frontend/src/pages/LegalEntityPage.tsx`·`.test.tsx`(신규), `App.tsx`(렌더링 한 줄).

- [ ] IT를 먼저 쓴다.
  - 미등록 GET은 빈 폼(`expectedVersion` 없음)이다. 최초 POST는 생성(버전 0)이고 수정은 버전이 증가한다.
  - 기존 행이 있는데 버전 없이 POST하면 409다. 버전이 어긋나도 409이며 입력값과 최신값을 보존한다.
  - 사업자등록번호는 숫자 10자리가 아니면 422이고, `1234567890`은 `123-45-67890`으로 저장된다. 사유가 비면 422다.
  - 다른 고객사는 격리된다. 감사 동작은 `LEGAL_ENTITY_SAVE`, 대상은 `LEGAL_ENTITY`다.
- [ ] `OrgCommands.execute`로 구현한다. 성공하면 `/admin/legal-entity?saved=true`로 303 응답한다.
- [ ] 프런트 테스트와 폼을 구현한다. 항목은 법인명·사업자등록번호·대표자명·변경 사유이고, 409일 때 최신값을 표시한다.
- [ ] 전체 프런트 테스트·빌드와 법인 IT 통과 후 커밋한다.

## Task 8: 통합·문서·검증(직접 수행)

- [ ] Task 6·7 브랜치를 작업 브랜치에 병합하고 충돌(`App.tsx`, 테스트)을 해결한다.
- [ ] README 기능 목록과 `docs/design/org-management.md`에 새 화면 계약 링크를 반영한다.
- [ ] 전체 프런트 테스트·빌드를 실행한다. Java 단위 테스트와 조직·조직장·인사·직무·법인·마이그레이션 IT를 실행한다.
- [ ] 로컬 앱을 전용 DB로 띄우고 PC 화면에서 확인한다. 조직 트리 편집·저장, 상위 변경, 조직장 배정 뒤 복귀, 결재 단위, 직무·법인 저장을 본다. 화면은 캡처한다.
- [ ] `docs/quality/organization-tree-management-20261202.md`에 실행한 검증과 못 한 검증을 기록하고 커밋한다.
