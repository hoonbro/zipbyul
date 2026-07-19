# ZipByul 저장소 아키텍처 검토 보고서

- 검토일: 2026-07-16
- 검토 범위: `api`, `web`, `collector`, `admin`, `db`, `contracts`, CI 및 배포 구성
- 검토 방식: 디렉터리명이나 README뿐 아니라 실제 import, SQL, 호출 흐름, 테스트와 빌드 구성을 확인했다.
- 변경 사항: 본 보고서 작성 외 코드 변경 없음

## 1. 요약 결론

현재 저장소는 하나의 제품을 구성하는 네 개의 실행 단위와 두 개의 공유 SSOT를 함께 관리하는 실용적인 모노레포다.

```text
ZipByul/
├── api/          Spring Boot API + 알림/보존 워커
├── web/          React/Vite PWA
├── collector/    Python 수집·정규화·이벤트 발행 워커
├── admin/        정적 운영자 콘솔
├── db/           PostgreSQL Flyway migration SSOT
├── contracts/    OpenAPI·enum 계약과 드리프트 검증기
├── scripts/      통합·운영·성능 검증
└── docker-compose*.yml
```

핵심 판단은 다음과 같다.

- 모노레포 유지가 적절하다. 공통 DB 스키마와 API 계약을 원자적으로 변경하고 CI에서 소비자를 함께 검증해야 하는 현재 규모에 부합한다.
- 애플리케이션은 Docker 이미지와 빌드 도구 기준으로 독립 실행·배포 가능하지만, API와 Collector가 같은 DB 테이블을 강하게 공유하므로 런타임과 버전 호환성은 완전히 독립적이지 않다.
- Frontend가 DB 구조나 Backend 내부 클래스에 직접 의존하지는 않는다. 의존 경계는 HTTP다.
- Collector는 Backend를 거치지 않고 DB에 직접 접근한다. 이는 의도된 구조지만, 공유 테이블의 다중 writer와 SQL 수준 계약이 사실상의 내부 API가 되었다.
- Backend의 현재 등급은 **계층형 아키텍처**다. 일부 순수 업무 규칙과 `PushSender` 포트가 있지만, 전반적으로 Controller → Service → `JdbcClient` 구조이며 명시적인 Application/Domain/Port 경계는 없다.
- 헥사고날 전환은 단일 Gradle 모듈을 유지한 채 패키지 경계부터 도입하는 것이 적절하다.
- 현재 장애·데이터 오류·보안 문제로 단정할 P0는 발견하지 못했다. 가장 큰 P1은 DB writer 소유권 예외, 알림 계층의 과도한 책임 혼합, 불완전한 계약 검증이다.

## 2. 저장소 구조와 실행 단위

### 실행 및 배포 단위

| 단위 | 실행 방식 | 데이터 및 외부 연동 |
|---|---|---|
| API | Java 21 Spring Boot 단일 JAR/Docker 이미지 | PostgreSQL, FCM, WebPush |
| Web | Vite 빌드 후 nginx 정적 서빙 | `/v1`을 API로 reverse proxy |
| Collector | Python 3.11 APScheduler Docker 프로세스 | 공공 API, PostgreSQL |
| Admin | nginx 정적 파일 | `/internal`을 API로 reverse proxy |
| DB migration | Flyway 10 일회성 서비스 | PostgreSQL 16 |

근거:

- `docker-compose.yml`은 `api`, `web`, `collector`, `admin`, `flyway`를 별도 서비스로 정의한다.
- API는 `api/build.gradle`, `api/settings.gradle` 기준 단일 Gradle 모듈이다.
- Collector의 운영 진입점은 `collector/collect.py`의 `run_scheduled()`이며 Docker는 `collect.py --schedule`을 실행한다.
- Web Docker 빌드는 `VITE_API_BASE_URL=""`을 사용하고 `web/nginx.conf`가 `/v1`을 API로 프록시한다.
- DB migration은 앱 내 Flyway가 아니라 별도 Flyway 컨테이너만 적용한다.

### 설정과 공통 계약

- 공통 인프라 환경 변수: `.env.example`
- API 런타임 설정: `api/src/main/resources/application.yml`
- Collector 설정: `collector/src/jipbyul_collector/common/settings.py`
- DB 스키마: `db/migration/V1...V34`
- HTTP 계약: `contracts/openapi.yaml`
- enum 문자열: `contracts/enums.yaml`
- 계약 검증: `contracts/contract_validator.py`의 `validate_repository()`
- 변경 영향별 CI: `.github/workflows/ci.yml`

### 모노레포 적합성

현재 규모에서는 모노레포가 적합하다. DB migration, Collector writer, API reader/worker, OpenAPI, Web 타입이 함께 변경되는 경우가 많다. CI 역시 DB 변경 시 API와 Collector를 모두 검증하고, 계약 관련 변경 시 Java/Python/TypeScript를 함께 검사한다.

저장소를 분리하면 migration과 양쪽 SQL 구현의 버전 호환, enum 변경의 다중 저장소 동기화, OpenAPI와 Web 릴리스 순서, 통합 테스트 orchestration을 별도로 관리해야 한다. 현 단계에서는 이 비용이 분리의 이점보다 크다.

### 모노레포에서 불분명한 경계

가장 큰 문제는 디렉터리가 아니라 DB writer 소유권이다.

- Collector는 정규화 테이블의 정상 writer다.
- API는 사용자·알림 테이블을 쓴다.
- `api/.../admin/PolicyEventAdminController.create()`는 `policy_events`와 `calendar_items`를 직접 쓴다.
- Collector와 API 모두 `domain_event`를 갱신한다. Collector의 `normalize/announcement.py:upsert_scheduled_event()`는 생성·일정 변경·취소를 담당하고, API의 `notification/OutboxClaimer`는 claim·retry·완료 상태를 담당한다. Collector의 `retention.py`도 `domain_event`를 배치 DELETE하는 세 번째 writer이며, 동일 쿼리에서 API 소유 `notification_logs`를 읽는 경계 횡단 읽기도 있다. owner/writer matrix에는 reader 축도 함께 기록해야 한다.
- `collection_job`과 `manual_announcement_queue`는 API가 생성하고 Collector가 처리 상태를 갱신하는 프로토콜 테이블이다.

실제 경계는 다음처럼 표현해야 정확하다.

```text
Collector-owned normalized data
API-owned user/notification data
Shared protocol tables
  - domain_event
  - collection_job
  - manual_announcement_queue
Documented exceptions
  - policy_events/calendar_items manual administration
```

## 3. 애플리케이션 간 경계

### Frontend → Backend

확인된 사실:

- Frontend는 `web/src/lib/api.ts:apiFetch()`를 통해 HTTP만 사용한다.
- 사용자 식별은 `X-Anonymous-Id` 헤더로 전달한다.
- Frontend에는 DB 테이블명이나 SQL 문자열 참조가 없다.
- 엔드포인트 호출은 주로 `web/src/lib/hooks.ts`에 모여 있다.

따라서 Frontend가 DB 또는 Backend 내부 구현에 직접 종속되지는 않는다. 다만 응답 타입은 `web/src/lib/types.ts`에 수동 복제되어 있다. `AnnouncementSummary` 등 일부 TypeScript 타입은 Java/OpenAPI 응답의 전체 필드를 표현하지 않는 부분 타입이다.

현재 `contracts/contract_validator.py:compare_routes()`는 다음을 검증한다.

- Spring route와 OpenAPI operation의 존재
- query/path/header parameter
- request body 존재 여부
- 인증 선언
- 성공 status와 최상위 response schema 이름
- 일부 enum 집합

Java record 필드와 OpenAPI 속성, TypeScript interface 속성의 동등성까지는 검증하지 않는다. 계약 중복은 통제되고 있으나 제거되지는 않았다.

### Collector → Backend/DB

확인된 사실:

- Collector와 Backend 사이 직접 HTTP 호출은 없다.
- Collector는 `common/db.py`의 `psycopg` connection pool로 DB에 직접 접근한다.
- 수집 adapter가 외부 응답을 해석한 뒤 normalize 함수를 호출한다.
- `normalize/announcement.py:upsert_announcement()`가 공고, 파생 이벤트, 캘린더를 처리한다.
- `normalize/transaction.py:upsert_transaction()`은 거래 취소·dedup·단지 registry·이벤트 발행을 처리한다.

직접 DB 접근은 현재 설계에서 결함이 아니라 의도된 integration boundary다. 문제는 DB 스키마가 타입이 있는 서비스 계약이 아니라 양쪽 애플리케이션의 SQL 문자열로 소비된다는 점이다. migration 변경은 API와 Collector의 동시 호환을 고려해야 하며, 독립 배포를 유지하려면 additive migration과 expand/contract 규칙이 필요하다.

### 동일 규칙의 중복

다음 규칙이 여러 계층에 복제된다.

- enum 문자열: YAML, Java enum/switch, Python frozenset, TypeScript 상수
- 공급유형→관심유형 매핑: `enums.yaml.match`, `user/InterestMatching.SUPPLY_TO_INTEREST`
- 이벤트별 관심 코드: `NotificationDispatcher.typeMatch()`와 `eventInterestCode()`
- 단지명 정규화:
  - Collector `normalize/complex_registry.py:normalize_complex_name()`
  - API `ComplexService.NORM`, `WatchService.NORM`
  - `V34__complex_registry_retention.sql` backfill SQL

현재 검증은 enum 집합에는 강하지만 매핑의 의미와 정규화 알고리즘의 동등성은 보장하지 않는다.

### 공통 코드

무분별한 `shared/common` 집합은 발견되지 않았다.

- API `common`은 예외, 보안 필터, CORS, 시간 유틸리티 중심이다.
- Collector `common`은 DB, 설정, 지역 조회 중심이다.

위험은 공통 디렉터리의 크기보다 `ApiException`과 `ErrorCode`가 업무 검증에서 직접 사용되어 HTTP 의미가 내부 규칙으로 침투하는 점이다. `AnnouncementStatus.parse()`가 대표적이다.

## 4. Backend 헥사고날 아키텍처 적합성

### 평가 등급: 계층형 아키텍처

현재 구조는 대체로 다음과 같다.

```text
Controller / Scheduled Component
            ↓
        *Service
            ↓
         JdbcClient
            ↓
        PostgreSQL
```

헥사고날 아키텍처로 보기 어려운 이유:

- DB outbound port가 없다.
- 대부분의 application service가 `JdbcClient`, SQL, `ResultSet`, API DTO를 동시에 다룬다.
- application input port가 없고 Controller가 concrete service에 직접 의존한다.
- persistence entity는 없지만 독립적인 domain entity도 거의 없다.
- 일부 Controller가 JDBC와 업무 규칙을 직접 수행한다.
- Spring annotation과 transaction이 핵심 orchestration 전반에 배치되어 있다.

반면 구조적 경계가 전혀 없는 상태는 아니다. 일반 public Controller 대부분은 얇고, 기능별 패키지와 DTO가 분리되어 있으며, 알림 외부 제공자에는 실제 outbound port가 있다.

### 현재 파일 매핑

#### Domain 후보

순수하거나 비교적 순수한 업무 타입·규칙:

- `announcement/AnnouncementFilter.java`
- `announcement/AnnouncementStatus.java` — 단, `ApiException` 의존
- `region/RegionScope.java` — SQL fragment를 생성하므로 persistence-aware policy
- `transaction/TransactionFilter.java`
- `user/AlertLevel.java`
- `user/InterestType.java`
- `user/InterestMatching.java`
- `notification/OutboxEvent.java`
- `notification/V2Delivery.java`
- `notification/push/PushOutcome.java`
- `notification/push/PushResult.java`
- `notification/push/PushTarget.java`
- `margin/dto/AnnouncementMargin.java`, `UnitMargin.java` — 계산 결과와 API 응답 역할 혼재

독립적인 aggregate/domain entity는 없다.

#### Application / Use Case

이름상 application service지만 DB adapter 역할이 혼합되어 있다.

- 조회: `AnnouncementService`, `CalendarService`, `ComplexService`, `FeedService`, `MarketIndexService`, `RegionService`, `TransactionService`, `WatchService`
- 사용자: `AnonymousUserService`, `PreferencesService`, `DeviceService`
- 알림: `NotificationDispatcher`, `V2FanoutService`, `V2DeliveryService`, `V2DigestService`, `NotificationReplayService`
- 운영: `ApiRetentionService`, `SafetyMarginService`

대표 사례:

- `AnnouncementService.list/detail()`은 필터 규칙, SQL 조립, DB mapping, 마진 결합, API DTO 생성을 함께 수행한다.
- `NotificationDispatcher`는 fan-out 정책, DND, 점수, SQL, device 상태, provider 전달을 함께 다루며 717줄이다.
- `PreferencesService.update()`는 HTTP 요청 DTO를 직접 받아 검증·저장·응답 mapping을 수행한다.

#### Inbound Port

명시적인 inbound port는 없다. 각 Service의 public method가 사실상의 use-case entry point다.

#### Outbound Port

명시적인 outbound port는 사실상 `notification/push/PushSender.java` 하나다. DB repository, clock, event store port는 없다.

#### Inbound Adapter

- 모든 `*Controller.java`
- `OutboxConsumer`
- `V2OutboxConsumer`
- `V2DeliveryConsumer`
- `V2DigestConsumer`
- `V2DigestCursorInitializer`
- `ApiRetentionConsumer`

`PolicyEventAdminController`, `AnnouncementAdminController`, `CollectionJobController`, `SourceHealthController`, `SourceStatusController`, `NotificationController`는 inbound adapter이면서 DB adapter 역할도 직접 수행한다.

#### Outbound Adapter

- 외부 push: `FcmPushSender`, `WebPushSender`
- DB: `JdbcClient`를 주입받는 Controller, Service, Claimer 전체

DB adapter가 별도 패키지에 있지 않고 application/inbound 클래스에 흩어져 있다.

#### Configuration / Bootstrap

- `JipbyulApiApplication`
- `CorsConfig`
- `InternalAuthFilter`
- `application.yml`
- Spring component scanning과 `@Value` wiring

### 위반 여부

| 검토 항목 | 결과 |
|---|---|
| Domain의 Spring/JPA/HTTP 의존 | 일부 위반. `AnnouncementStatus`→`ApiException`→HTTP status, `RegionScope`→SQL |
| Application의 Controller DTO 의존 | 위반. `PreferencesService.update(PreferencesRequest)` 등 |
| Controller의 업무 규칙 수행 | 일부 위반. Admin Controller validation·transaction·SQL |
| Repository 구현 직접 사용 | 광범위하게 위반. `JdbcClient` 직접 사용 |
| 이름만 Use Case | 해당 없음. 아직 UseCase/Port 명칭을 도입하지 않음 |
| 기계적 Port 과잉 | 해당 없음 |
| Domain/Persistence entity 분리 | 둘 다 없음. JDBC projection 중심 |
| 외부 접근과 핵심 규칙 혼합 | 알림, 공고, 선호 설정에서 명확 |
| 바깥 방향 의존 | Service → Spring JDBC/API DTO로 위반 |
| 순환 package 의존 | 정적 import 기준 주요 순환은 확인하지 못함 |
| 공통 유틸리티 경계 우회 | 심각하지 않으나 `ApiException`, `Times`가 광범위하게 사용됨 |

## 5. 대표 요청 및 이벤트 흐름

### 공고 목록 조회

```text
Web useAnnouncements
→ GET /v1/announcements
→ AnnouncementController.list
→ AnnouncementService.list
→ SafetyMarginService.compute
→ JdbcClient
→ housing_announcements / announcement_* / transactions
```

- HTTP 생성: `web/src/lib/hooks.ts:useAnnouncements()`
- Inbound adapter: `AnnouncementController.list()`
- 필터·SQL·pagination: `AnnouncementService.list()`
- 마진 결합: `AnnouncementService.attachMargins()`

건너뛴 계층과 혼합 책임:

- inbound port가 없다.
- application과 outbound DB adapter가 동일 클래스다.
- 별도 domain model 없이 API DTO에 직접 mapping한다.
- `RegionScope`가 SQL 조건을 반환한다.

### 사용자 선호 저장

```text
PUT /v1/preferences
→ PreferencesController.update
→ PreferencesService.update
→ AnonymousUserService.requireActive
→ JdbcClient
→ user_preferences / user_watch_regions / notification_digest_cursor
```

Controller는 비교적 얇다. 다만 Controller DTO인 `PreferencesRequest`가 Service signature에 들어가며 enum·기본 시간·지역 검증과 SQL이 하나의 Service에 있다. CRUD 성격이므로 무거운 aggregate는 필요하지 않지만 저장 capability를 분리할 가치는 있다.

### Collector 이벤트 → 알림 발송

```text
공공 API
→ MolitAdapter / ApplyhomeAdapter
→ upsert_transaction / upsert_announcement
→ PostgreSQL normalized table + domain_event
→ V2OutboxConsumer
→ OutboxClaimer
→ V2FanoutService + NotificationDispatcher.planFanout
→ notification_inbox / notification_delivery
→ V2DeliveryConsumer
→ V2DeliveryService
→ PushSender
→ FCM 또는 WebPush
```

확인된 장점:

- 애플리케이션 사이를 HTTP로 결합하지 않고 DB outbox로 연결한다.
- claim token, lease, `FOR UPDATE SKIP LOCKED`, retry를 구현했다.
- push provider는 `PushSender` 포트 뒤에 있다.

혼합 책임과 위험:

- fan-out domain policy가 `NotificationDispatcher` 내부에서 JDBC enrichment·텍스트 생성·legacy delivery와 결합되어 있다.
- `OutboxConsumer`/`V2OutboxConsumer`는 `notification.fanout-v2.enabled`에 대해 `@ConditionalOnExpression`으로 상호 배타적이라 동시 활성화는 불가능하다. 다만 `LegacyDeliveryDrainConsumer`까지 포함해 코드상 세 경로가 남아 있어 유지비와 회귀 범위는 여전히 크다.
- 규칙 변경 시 두 경로의 의미 동등성을 함께 확인해야 한다.

## 6. 현실적인 목표 구조

### 저장소 전체

```text
ZipByul/
├── api/                 # Spring API와 API-owned worker
├── web/                 # PWA
├── collector/           # 수집·정규화 writer
├── admin/               # 운영 UI
├── contracts/
│   ├── openapi.yaml
│   ├── enums.yaml
│   └── validation/
├── db/
│   ├── migration/
│   └── diagnostics/
├── docs/
│   └── architecture/
│       ├── data-ownership.md
│       └── compatibility-policy.md
├── scripts/
└── docker-compose*.yml
```

별도 `shared` 소스 모듈은 만들지 않는 것이 좋다. 공유할 것은 실행 코드가 아니라 OpenAPI, enum, DB migration, 호환성 정책이다.

### Backend 내부

단일 Gradle 모듈을 유지하고 feature-first 패키지로 전환한다.

```text
com.jipbyul.api
├── announcement/
│   ├── domain/
│   │   └── AnnouncementStatus.java
│   ├── application/
│   │   ├── AnnouncementQueryService.java
│   │   ├── port/in/QueryAnnouncements.java
│   │   └── port/out/LoadAnnouncements.java
│   └── adapter/
│       ├── in/web/AnnouncementController.java
│       └── out/jdbc/JdbcAnnouncementQueryRepository.java
├── preference/
│   ├── domain/
│   │   ├── AlertLevel.java
│   │   └── PreferencePolicy.java
│   ├── application/
│   │   ├── PreferenceService.java
│   │   └── port/out/PreferenceStore.java
│   └── adapter/
│       ├── in/web/
│       └── out/jdbc/
├── notification/
│   ├── domain/
│   │   ├── DeliveryDecision.java
│   │   ├── NotificationPolicy.java
│   │   └── NotificationSchedule.java
│   ├── application/
│   │   ├── FanoutService.java
│   │   ├── DeliveryService.java
│   │   └── port/out/
│   │       ├── EventQueue.java
│   │       ├── NotificationStore.java
│   │       └── PushGateway.java
│   └── adapter/
│       ├── in/scheduler/
│       └── out/{jdbc,fcm,webpush}/
├── query/                # 단순 조회 기능의 얇은 application/read model
├── bootstrap/
└── common/               # HTTP error, cross-cutting config만
```

적용 원칙:

- CRUD까지 aggregate나 domain event를 강제하지 않는다.
- 단순 조회는 domain entity를 거치지 않고 application read model을 반환해도 된다.
- DB port는 클래스마다 만들지 않고 `LoadAnnouncements`, `PreferenceStore`, `NotificationStore`처럼 capability 단위로 둔다.
- 기존 `PushSender`는 outbound port로 재사용하거나 이름만 정리한다.
- Gradle 멀티모듈은 당장 도입하지 않는다.
- 패키지 의존성이 안정된 후 독립 배포·의존성 격리가 실제로 필요할 때만 빌드 모듈 분리를 검토한다.

## 7. 개선 우선순위

### P0

확정된 P0 없음.

시크릿 파일은 `.gitignore`에 의해 제외되고 tracked 상태가 아니었다. `/internal/*`는 `InternalAuthFilter`에서 토큰 미설정 시 fail-closed로 동작한다.

### P1

#### 정규화 데이터 writer 소유권 예외

- 문제: API가 `policy_events`와 `calendar_items`를 직접 쓴다.
- 근거: `PolicyEventAdminController.create()`.
- 영향: Collector의 정규화·dedup·이벤트 발행 규칙과 다른 쓰기 경로가 생기며 schema 변경 시 writer를 누락하기 쉽다.
- 권장 방향: 공고처럼 API는 manual command queue만 쓰고 Collector가 정규화하도록 통일하거나, 정책 데이터만 API-owned라는 예외를 명시적으로 문서화한다.
- 예상 범위: DB queue migration, Admin API, Collector drain, 통합 테스트.
- 선행 작업: 테이블별 owner/writer matrix.
- 과설계 주의: 범용 메시지 브로커는 필요 없다. PostgreSQL queue면 충분하다.

#### 알림 핵심 정책과 인프라 혼합

- 문제: `NotificationDispatcher`가 정책, SQL, enrichment, 텍스트, legacy delivery를 모두 담당한다.
- 영향: 점수·DND 규칙 변경이 persistence와 delivery 회귀를 동반한다.
- 권장 방향: `decide`, DND/digest 시간 계산, 관심 매칭을 순수 `NotificationPolicy`로 먼저 추출하고 기존 SQL은 유지한다.
- 예상 범위: notification 패키지와 기존 테스트.
- 선행 작업: V1/V2 중 운영 기준 경로 확정.
- 과설계 주의: 이벤트·사용자·기기마다 port를 만들지 않는다.

#### DB 접근이 application/inbound 계층에 분산

- 문제: 다수의 Controller/Service/Claimer가 `JdbcClient`를 직접 사용한다.
- 영향: 테스트 격리, transaction 경계 파악, schema 영향 분석이 어렵다.
- 권장 방향: 변경이 잦은 쓰기 기능과 복잡한 조회부터 capability repository로 이동한다.
- 예상 범위: notification, preference, admin부터 단계 적용.
- 선행 작업: 패키지 구조와 naming rule.
- 과설계 주의: 모든 단순 SELECT를 개별 repository interface로 만들지 않는다.

#### 계약 검증이 모델 속성 드리프트를 잡지 못함

- 문제: OpenAPI route와 최상위 schema 이름은 검증하지만 Java/TypeScript 필드 구조는 비교하지 않는다.
- 영향: Backend 응답 필드 변경이 Web compile 단계에서 감지되지 않을 수 있다.
- 권장 방향: OpenAPI 기반 TypeScript 타입 생성 또는 schema-to-TypeScript 검증을 CI에 추가한다.
- 예상 범위: contracts와 web 타입 import.
- 선행 작업: 생성 파일과 수동 UI model의 역할 구분.
- 과설계 주의: Java 서버 전체를 OpenAPI codegen 산출물에 종속시킬 필요는 없다.

#### Legacy/V2 알림 동시 유지

- 문제: `NotificationDispatcher` legacy 처리와 V2 fan-out/delivery가 설정으로 병존한다. `OutboxConsumer`/`V2OutboxConsumer`는 `notification.fanout-v2.enabled` 기준 `@ConditionalOnExpression`으로 상호 배타적이라 동시 활성화 자체는 불가능하지만, `LegacyDeliveryDrainConsumer`까지 세 경로가 코드에 남아 있다.
- 영향: 설정 조합 오류보다는 수정 사항의 이중 반영, 운영 장애 분석 난이도 증가, 세 경로 유지비가 핵심 위험이다.
- 권장 방향: V2 완료 조건과 rollback window를 명시하고 legacy 제거 시점을 정한다.
- 예상 범위: notification과 운영 문서, 필요 시 additive migration.
- 선행 작업: backlog diagnostic과 운영 지표 확인.
- 과설계 주의: 검증 없이 legacy 테이블과 코드를 즉시 삭제하지 않는다.

### P2

- `AnnouncementService`와 `FeedService`가 여러 concrete service를 직접 조합하여 기능 간 변경 전파가 크다.
- `RegionScope.condition()`처럼 업무 타입이 SQL을 생성한다.
- API 응답 DTO와 domain 계산 결과가 같은 타입으로 사용된다.
- Collector `BaseAdapter`가 실행 lifecycle, health, raw 저장, event 발행을 모두 제공한다.
- 단지명 정규화 알고리즘이 Python, Java SQL, migration SQL에 반복된다.
- 아키텍처 의존 방향을 검증하는 ArchUnit 테스트가 없다.
- Web의 `Transactions.tsx` 등 일부 page가 API 조립·상태·표현을 과도하게 함께 담당한다.

### P3

- 단일 Gradle 모듈을 여러 모듈로 분리
- 공통 enum 런타임 라이브러리 배포
- 메시지 브로커 도입
- 모든 조회에 domain entity 적용
- 모든 Service public method에 별도 UseCase interface 생성
- 전체 Web 타입과 Java DTO를 한 번에 codegen 구조로 전환

## 8. 단계적 전환 계획

이 저장소에는 **신규 기능 우선 + 고위험 기존 기능의 선택적 이동** 혼합 전략이 적합하다.

신규 기능에만 목표 구조를 적용하면 기존 `NotificationDispatcher` 같은 핵심 부채가 영구화된다. 반대로 모든 기존 기능을 먼저 이동하면 장기간 기능 가치가 없는 구조 변경이 된다.

### 1단계: 경계 명문화

1. 테이블별 owner/writer/reader matrix 작성
   - verify: API와 Collector의 모든 INSERT/UPDATE/DELETE가 matrix에 포함됨
2. package dependency 규칙과 목표 용어 정의
   - verify: `adapter → application → domain` 예외가 문서화됨
3. ArchUnit으로 domain의 Spring/JDBC/HTTP 의존 금지
   - verify: 기존 예외를 좁은 allowlist로 두고 신규 위반이 실패함

완료 조건: 코드 이동 없이 신규 경계 위반을 막을 수 있어야 한다.

### 2단계: 알림 정책 순수화

1. `decide`, 점수 clamp, DND, digest scheduling을 순수 domain policy로 추출
2. 기존 Dispatcher는 새 policy를 호출하되 SQL과 provider 흐름은 유지
3. 기존 단위·Postgres 통합 테스트 유지

완료 조건:

- domain policy 테스트에서 Spring context와 DB가 필요하지 않음
- 기존 V2 notification integration test가 모두 통과
- API 응답과 DB schema 변경 없음

### 3단계: 알림 outbound 경계 확립

1. `OutboxClaimer`와 delivery persistence를 `EventQueue`/`NotificationStore` capability로 정의
2. JDBC 구현을 `adapter.out.jdbc`로 이동
3. 기존 `PushSender`를 outbound port로 유지
4. scheduler consumer는 application service만 호출

완료 조건:

- application package에서 `JdbcClient` import 제거
- provider mock으로 delivery use case 테스트 가능
- claim fencing·retry Postgres 테스트 유지

### 4단계: 사용자 선호 쓰기 전환

1. HTTP DTO를 application command로 변환
2. `PreferenceStore` 하나로 preference/watch-region 저장 경계 정의
3. 기본값·검증을 domain/application으로 이동
4. 기존 transaction 경계 유지

완료 조건:

- Controller가 DTO 변환과 HTTP status만 담당
- application이 `PreferencesRequest`와 `JdbcClient`에 의존하지 않음
- 기존 Postgres 테스트와 OpenAPI 계약 통과

### 5단계: 복잡 조회의 read adapter 분리

우선순위는 `AnnouncementService`, `FeedService`, `ComplexService` 순이다.

- SQL과 `ResultSet` mapping을 JDBC read adapter로 이동한다.
- application은 read model 조합과 권한·정책만 수행한다.
- 단순 `SourceStatusController` 같은 조회는 필요가 생길 때까지 유지할 수 있다.

완료 조건:

- 공고 pagination/filter/margin 결과가 기존과 동일
- 실행 계획·성능 회귀 없음
- 불필요한 aggregate 생성 없음

### 6단계: 애플리케이션 간 writer 정리

1. `PolicyEventAdminController` 예외를 유지할지 queue 방식으로 통일할지 결정
2. 공유 protocol table의 상태 전이와 컬럼 ownership 문서화
3. migration은 expand/contract 방식으로 적용

완료 조건:

- writer가 둘 이상인 각 컬럼에 명확한 소유자가 있음
- 구버전 API와 신버전 Collector 또는 반대 조합에서 additive migration이 안전함
- compose smoke와 데이터 품질 gate 통과

## 9. 최종 권고

### 지금 당장 해야 할 작업 5개

1. DB 테이블·컬럼별 writer/reader ownership matrix 작성.
2. 알림 V2 운영 완료 조건과 legacy 제거 기준 확정.
3. `NotificationDispatcher`의 순수 정책 분리를 위한 characterization test 보강.
4. ArchUnit으로 `domain`의 Spring/JDBC/HTTP 의존 금지 규칙 추가.
5. OpenAPI와 TypeScript 필드 구조 드리프트 검출 또는 타입 생성 도입.

### 지금은 하지 않아도 되는 작업

- Gradle 멀티모듈 전환
- 저장소 분리
- Kafka/RabbitMQ 도입
- JPA 전환
- 모든 클래스에 inbound/outbound port 생성
- 단순 조회마다 aggregate와 repository interface 생성
- Collector까지 동일한 헥사고날 패키지 명칭으로 전면 재구성
- 전체 Web page 동시 리팩터링

### 헥사고날을 도입했지만 실패할 가능성이 높은 지점

- 패키지명만 `domain/application/adapter`로 바꾸고 application에 `JdbcClient`와 API DTO가 남는 경우
- 모든 Service에 1:1 interface를 만들어 port 수만 늘어나는 경우
- 조회 모델까지 억지로 domain entity로 변환해 mapping 코드만 증가하는 경우
- DB 공유 경계를 해결하지 않은 채 Backend 내부 구조만 정리하는 경우
- `NotificationDispatcher`를 여러 클래스로 쪼개지만 정책과 SQL 의존을 그대로 분산하는 경우
- 기존 기능은 방치하고 신규 기능에만 새 구조를 적용해 두 아키텍처가 영구 공존하는 경우
- 멀티모듈 빌드가 패키지 의존 규칙보다 먼저 도입되어 개발 속도만 저하되는 경우

## 10. 검증 및 미확인 영역

검토 중 실행한 검증:

- API: `./gradlew test --no-daemon` 통과
- Collector: `ruff check .` 통과, 59개 테스트 통과
- Contracts: 4개 테스트 및 repository validator 통과
- Web: lint, 23개 테스트, production build 통과
- 검토 시점 tracked diff 없음

확인하지 못한 영역:

- 실제 운영 환경 변수와 알림 feature flag의 현재 값
- 운영 DB 데이터량과 실제 query plan
- 실제 FCM/WebPush 자격 증명을 이용한 end-to-end 전달
- 외부 공공 API의 실응답
- Compose 외 별도 배포 플랫폼 존재 여부

따라서 알림 V1/V2 중 실제 운영 경로, 운영 성능, 외부 연동 성공 여부는 확정하지 않았다.
