# WorkLog 주 52시간 공개 배포와 검증

2026년 11월 30일 22시 33분 32초(서울)에 커밋 `3038d418ecd295c9d772d18f7dadb2037af62963`을 공개 WorkLog에 반영했다. 주 52시간 탭에서 계산 결과가 없는 지난 근무일을 ‘확인 전’ 일수에 포함한다. [WorkLog 공개 데모](https://worklog.inhaaa.com/demo)

| 항목 | 확인 결과 |
| --- | --- |
| 앱 이미지 | `sha256:b09dd46883c22fbcc03bab195dbf4c597b3c7a0dc4c6a216f77a0a3679fda77a` |
| 빌드 JAR와 실행 중인 JAR의 SHA-256 | `822edf18de79ad4532bd4ad2efde47e34afe24bef251afb655cb82b0fe517f13` |
| 스키마 | 기존 WorkLog DB 컨테이너와 전용 볼륨 · V50 Flyway 이력 지문 일치 |
| 서버 증적 | `/srv/worklog/.local/public-weekly-20261130/complete.json` |

- 테스트한 JAR를 기존 공개 앱 이미지 위에 한 레이어로 추가하고 WorkLog 앱을 교체했다. 기존 컨테이너 55개의 ID·이미지·기동 시각과 Caddy 상태·설정 지문은 배포 전후 일치했다. WorkLog는 HTTPS 200·`UP`, 기존 데모와 포트폴리오는 200, PriceSys는 인증 응답 401을 반환했다.
- 첫 시도의 Docker 준비 검사에서 시간이 초과되어 이전 앱으로 복귀했다. WorkLog 루프백 `/actuator/health` 응답으로 준비를 판단하도록 고친 뒤 반영을 마쳤다.
- 공개 DB를 읽기 전용으로 조회해 실근로 합계가 48시간 이상인 사원-주가 0건임을 확인했다. 공개 가상 담당자로 로그인해 10월 주 52시간 탭과 ‘확인 전’ 열을 열고 로그아웃했다.
- 배포 뒤 실행 중인 앱과 SHA-256이 일치하는 JAR를 격리 PostgreSQL V50에서 기동했다. 실제 Chrome에서 9월 28일~10월 4일의 **실근로 48시간 · 확인 전 1일**을 확인했다. 지난 근무일인 9월 30일의 계산 결과는 조회 전후 모두 0건이었다. [주 52시간 통합 테스트](../../src/test/java/kr/tna/WeeklyHoursWebIT.java)
