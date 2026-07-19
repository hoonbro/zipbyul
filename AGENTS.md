# ZipByul Agent Guide

이 파일은 저장소에서 작업하는 모든 코딩 에이전트의 공통 지침이다. `CLAUDE.md`를 포함한 도구별 지침은 이 파일과 모순되어서는 안 된다.

## 1. 작업 원칙

- 구현 전에 요구사항, 영향 범위, 검증 방법을 짧게 정리한다.
- 결과를 바꾸는 모호함은 질문한다. 사소하고 되돌릴 수 있는 사항은 가정을 명시하고 진행한다.
- 요청을 해결하는 최소 변경만 한다. 관련 없는 리팩터링, 포맷 변경, 기능 추가는 하지 않는다.
- 기존 코드 스타일과 구조를 따른다. 새 추상화는 반복되는 실제 필요가 있을 때만 만든다.
- 변경으로 새로 생긴 미사용 코드와 import는 제거하되, 기존의 무관한 문제는 삭제하지 말고 알린다.
- 버그 수정은 가능하면 실패를 재현하는 테스트를 먼저 추가한다.
- 외부 API, DB, 알림처럼 현실적으로 발생 가능한 경계 실패는 처리한다. 추측성 방어 코드는 추가하지 않는다.

다단계 작업은 다음 형식으로 성공 조건을 제시한다.

```text
1. [작업] -> verify: [검증]
2. [작업] -> verify: [검증]
```

## 2. 아키텍처 경계

집별은 서울 부동산 정보를 수집해 비회원 사용자에게 피드와 알림으로 제공하는 모노레포다.

```text
공공 API -> collector(Python) -> PostgreSQL -> api(Spring) -> web(PWA)
```

- `collector/`: 공공 API 수집, 정규화, 멱등 적재, `base_score` 계산, `domain_event` 발행을 담당한다. `ADMIN_MANUAL/POLICY_ANNOUNCEMENT` 정책 행과 해당 `POLICY` 캘린더 예외를 제외한 정규화 테이블의 유일한 writer다.
- `api/`: 정규화 데이터를 읽어 API와 알림을 제공한다. `user_*`, `notification_*` 등 API 소유 테이블만 읽고 쓴다.
- `db/`: PostgreSQL 스키마의 유일한 관리 지점이다.
- `contracts/`: enum 문자열과 HTTP API 계약의 SSOT다.
- `web/`: React/Vite 기반 PWA다. 백엔드 계약을 임의로 재정의하지 않는다.
- `admin/`: 내부 운영자 화면이다. `/internal/*` 보호를 전제로 한다.

Collector와 API 사이에 직접 호출을 추가하지 않는다. 두 계층의 경계는 공유 PostgreSQL과 명시된 계약이다. 소유권 예외가 필요하면 구현 전에 사용자에게 알린다.

## 3. SSOT 규칙

- 스키마 변경은 `db/migration/`에 새 Flyway 버전 파일을 추가해 수행한다.
- 이미 커밋된 migration을 수정하거나 삭제하지 않는다. 현재 최대 버전을 확인한 뒤 다음 번호를 사용한다.
- Spring 내부 Flyway나 ORM 스키마 자동 생성을 활성화하지 않는다.
- enum 또는 코드 문자열을 변경할 때는 `contracts/enums.yaml`을 기준으로 Python, Java, Web의 영향을 함께 확인한다.
- API 경로, 요청, 응답 또는 에러 계약을 변경할 때는 `contracts/openapi.yaml`과 구현을 동기화한다.
- 모든 업무 시각과 일정 계산은 `Asia/Seoul`을 기준으로 한다. 저장 형식이나 API 계약이 별도로 UTC를 요구하면 변환 경계를 명시한다.

## 4. 보안과 외부 연동

- `.env`, `secrets/`, 서비스 계정 JSON, API 키, 토큰을 출력하거나 커밋하지 않는다.
- 공공 API 요청 URL에는 `serviceKey` 같은 비밀값이 포함될 수 있으므로 전체 URL을 로그에 남기지 않는다.
- 테스트와 일반 검증에서 실제 공공 API를 호출하지 않는다. fixture, mock 또는 MSW를 우선 사용한다.
- `/internal/*`는 `X-Internal-Token`이 없을 때 거부되는 fail-closed 동작을 유지한다.
- FCM/WebPush 자격 증명이 없을 때의 비활성화 동작을 임의로 완화하지 않는다.

## 5. 변경 영역별 검증

변경한 영역에 해당하는 최소 검증을 실행한다. 여러 영역이나 공유 계약을 건드렸다면 관련 검증을 모두 실행한다.

### Spring API (`api/`)

- Java 21을 사용한다.
- 실행: `cd api && ./gradlew bootRun`
- 검증: `cd api && ./gradlew test --no-daemon`

### Python Collector (`collector/`)

- Python 3.11 이상과 프로젝트 가상환경을 사용한다.
- 의존성 설치: `cd collector && pip install -e '.[dev]'`
- 린트: `cd collector && ruff check .`
- 테스트: `cd collector && pytest -q`

### Web (`web/`)

- `packageManager`에 명시된 pnpm을 사용하고 lockfile을 유지한다.
- 설치: `cd web && pnpm install --frozen-lockfile`
- 검증: `cd web && pnpm lint && pnpm test && pnpm build`

### Database (`db/`)

- 새 PostgreSQL 16 데이터베이스에 V1부터 모든 migration이 적용되는지 확인한다.
- 가능하면 저장소의 `docker-compose.yml` 또는 CI와 동일한 Flyway 10 환경을 사용한다.
- 데이터 파괴 가능성이 있는 migration은 명시적인 사용자 승인 없이 추가하지 않는다.

### 통합 변경

- 로컬 전체 기동은 루트에서 `docker compose up -d`를 사용한다.
- `contracts/`, DB 스키마 또는 계층 경계를 변경했다면 영향받는 모든 소비자를 점검한다.

검증을 실행할 수 없으면 실행하지 않은 명령과 이유를 최종 보고에 명시한다.

## 6. 변경 완료 기준

- 모든 변경 줄이 요청이나 그 검증에 직접 연결된다.
- 관련 테스트, 린트, 빌드가 통과한다.
- migration과 계약 파일이 구현과 일치한다.
- 시크릿이나 생성 산출물이 diff에 포함되지 않는다.
- 기존의 무관한 사용자 변경을 덮어쓰지 않는다.
