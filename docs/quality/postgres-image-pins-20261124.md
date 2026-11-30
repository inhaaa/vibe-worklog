# PostgreSQL 이미지 고정 버전 갱신과 자체 이미지 회귀

2026-11-24 서울 기준. [공통 PG 이미지](../../infra/postgres/Dockerfile)가 빌드되지 않아 테스트가 XML·LLVM을 제거하지 않은 stock 컨테이너로 돌던 상태([이전 기록](account-provisioning-20261124.md#검증-환경))를 바로잡았다. 결정 근거는 [ADR-0004](../adr/0004-postgresql-without-xml.md)를 따른다.

## 원인과 변경

| 고정 항목 | 확인 결과(PGDG·Debian 색인, 2026-11-24) | 조치 |
| --- | --- | --- |
| `postgresql-common-dev=293.pgdg12+1` | 색인에서 빠짐. 294.pgdg12+2·295.pgdg12+1·297.pgdg12+1만 있음. `apt-get` 종료 100 | **297.pgdg12+1**로 변경. 받은 `.deb` SHA256 `813be381…eeba`가 서명된 Packages 색인 값과 같음 |
| `postgresql-18=18.6-1.pgdg12+2` source | 18.7-1.pgdg12+2·+5와 함께 아직 Sources 색인에 있음 | 유지. 받은 `.dsc`·`orig.tar.bz2`·`debian.tar.xz` SHA256이 기존 값·`.dsc` Checksums-Sha256과 모두 같음 |
| `libssl3`/`openssl=3.0.22-1~deb12u2` | bookworm-security에 있음 | 유지 |
| 기반 이미지 `postgres:18.6-bookworm@sha256:bbf8…20fc` | digest로 계속 받을 수 있음. 태그는 재빌드돼 현재 `f1ea2a1a…94c5`를 가리킴 | 유지. 서버·클라이언트는 자체 DEB로 덮어쓰고 OpenSSL은 명시 버전으로 올림 |

빌드 규칙 패키지가 바뀌었으므로 같은 source라도 산출물을 구분하려고 패키지 version을 `18.6-1.pgdg12+2+worklog1` → **`+worklog2`**로 올렸다(`PG_VERSION`, label, changelog, 설치 검사). runtime의 `worklog-no-xml-build.txt`에 빌드 규칙 버전과 SHA256 줄을 추가했다. XML/XSLT/LLVM 제외 flags, 빌드 profile, upstream regress, runtime `test ! -e` 4개, gosu SHA256은 그대로다. PostgreSQL 18.7로 올리지 않은 이유: 18.6 source가 아직 받아지고 hash가 같아 변경 범위를 빌드 규칙 하나로 줄일 수 있다. 18.6 source가 색인에서 빠지면 18.7(`18.7-1.pgdg12+5`, 색인 `.dsc` SHA256 `0a7af2ac…1123`)로 옮기고 같은 검증을 다시 한다.

## 검증

Windows 11, Docker Desktop 4.96.3(엔진 29.9.3), Temurin 25.0.5.1, Node 22.14.0, Chrome 158. `TNA_TEST_JDBC_URL` 미설정.

| 검사 | 결과 |
| --- | --- |
| 이미지 콜드 빌드(`docker build`, legacy builder) | 성공. hash 검사 5개(common-dev·dsc·orig·debian·gosu) OK, upstream SQL regress `All 231 tests passed`. runtime `postgres 18.6 (Debian 18.6-1.pgdg12+2+worklog2)`, server/client `+worklog2`, libssl3/openssl `3.0.22-1~deb12u2`, `libxml2.so.2` 없음 |
| Maven 전체(`mvnw verify`, Testcontainers가 같은 Dockerfile로 빌드, 12분 29초) | 단위 261개 통과. 통합 926개 중 실패 0, 오류 1. 프런트엔드 타입 검사·Vite 빌드 통과 |
| 오류 1개 | `LeaveWorkflowIT.monthlyLeaveMustCoverEachUsageDateAtSubmissionAndAtDelayedApproval:236` `NoSuchElement`. 이전 기록의 날짜 의존 실패와 같음(오늘 기준 다음 월요일 11-30). 이미지와 관계없음 |
| 이전에 환경 때문에 못 돌던 테스트 | 모두 통과: `LocalDemoBootstrapIT` 8, `PublicDemoBootstrapIT` 5, `LocalDemoApprovalSetupIT` 8, `LocalDemoIdentitySetupIT` 5, `PublicDemoPersonnelFillIT` 10, `PostgresImageSecurityIT` 6(SQL/XML·COPY binary 거부) |
| 개통 브라우저 시나리오([자동 검증](../development/local.md#자동-검증) 절차 그대로, 2분 26초) | 처음 실행. 모바일 390×844(터치)·PC 1440×900 각각 9단계 통과: 운영자 개통 → 메일 활성화·첫 로그인 → 조직·근무조 → 근무일·허용망 → 결재자 입사 확정·역할·첫 로그인 → 직원 입사 확정·최초 접속 대기 → 결재선·미리보기 → 사번·생년월일 첫 로그인과 첫 출근 → 5회 잠금·초기화·재접속. 추가로 두 회사·두 메일 수신, 별도 세션 결재 역할 저장·재조회 통과. 결과·캡처는 `target/customer-opening-browser` |

## 범위 밖

- 기존 Compose 볼륨의 물리 클러스터를 새 `+worklog2` 이미지로 기동하는 확인, SBOM·취약점 재스캔은 하지 않았다. 같은 18.6 source·storage 형식이라 호환을 예상하지만 실행 확인은 아니다.
- 공개 데모 배포, 실제 메일, 외부 서버는 포함하지 않았다. 원격 Push 없음.
