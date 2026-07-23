# 데이터 소유권과 공유 PostgreSQL 경계

이 문서는 API와 Collector가 공유 PostgreSQL을 사용할 때의 owner, writer, reader 책임을 정의한다. 스키마 자체의 SSOT는 `db/migration/`, enum과 HTTP 계약의 SSOT는 `contracts/`다.

공유 command queue와 `domain_event`의 컬럼별 상태 전이는 [shared-db-protocols.md](./shared-db-protocols.md)를 따른다.

## 원칙

- Collector는 외부 원천 데이터의 수집·정규화·파생 데이터와 domain event 생성을 소유한다.
- API는 익명 사용자, 선호, 관심 대상, 기기, 알림 inbox/delivery를 소유한다.
- 공유 프로토콜 테이블은 테이블 전체가 아니라 상태와 컬럼 단위로 writer 책임을 나눈다.
- 수동 정책 콘텐츠는 공식 원천 adapter가 없는 운영 입력이므로 API-owned 예외로 둔다.
- migration은 양쪽 애플리케이션이 순차 배포되어도 동작하도록 additive하게 작성한다.

## 소유권 표

| 데이터 | Owner | Writer | Reader | 책임 |
|---|---|---|---|---|
| `source_registry`, `source_health_status`, `collect_job_log`, `raw_payload` | Collector | Collector | API, Collector | 수집 원천·상태·원문·실행 결과 |
| `housing_announcements`, `announcement_*` | Collector | Collector | API | 공고 정규화와 상세 구조 |
| `real_estate_transactions`, `transaction_source_snapshot`, `housing_complex` | Collector | Collector | API, Collector | 실거래 정규화·대사·검색 registry |
| `housing_complex_canonical`, `housing_project`, `market_area`, 각 `*_revision` | Collector | Collector | API, Collector | Phase 1 canonical UUID·known-at identity와 공간 membership |
| `housing_complex_geocode_status` | Collector | Collector | API, Collector | 도로명주소 좌표 매칭 결과·재시도 시점. identity 검증 승격 근거가 아님 |
| `margin_source_artifact`, terms/verification/retention event·current | Collector | Collector | API, Collector | private object storage 원문 metadata, 검증·이용조건·보존 상태 |
| `transaction_revision`, `transaction_price_component`, `market_index_revision`, 공고/unit revision | Collector | Collector | API, Collector | 계산용 append-only known-at 입력. source PoC 전에는 평가 부적격 |
| `market_indices`, `market_index_snapshots`, `market_index_values` | Collector | Collector | API | 외부·자체 지표 |
| `anonymous_users`, `user_preferences`, `user_watch_*`, `user_devices` | API | API | API | 비회원 사용자와 개인화 설정 |
| `notification_inbox`, `notification_delivery`, `notification_digest_*`, `notification_replay_audit` | API | API | API, Collector retention 일부 | V2 알림 fan-out·전달·요약·재처리 |
| `domain_event` | Shared protocol | Collector: 생성·일정·취소·retention 삭제. API: claim·retry·완료·replay | API, Collector | 양쪽 writer는 상대 소유 상태를 덮어쓰지 않는다. |
| `collection_job` | Shared protocol | API: command 생성. Collector: RUNNING/완료 결과 | API, Collector | 운영자 수기 수집 queue |
| `manual_announcement_queue` | Shared protocol | API: draft/publish command. Collector: 처리 결과 | API, Collector | 수동 공고 command queue |
| `margin_review_command`, `margin_review_command_approval` | Shared protocol | API: 인증된 PENDING command와 독립 approval 생성. Collector: claim·terminal 상태 | API, Collector | Phase 1 identity·가격·artifact 검토 queue. 정규화 테이블 직접 수정 금지 |
| `margin_review_command_result` | Collector | Collector | API, Collector | command 결과 revision/event의 typed FK |
| `margin_evaluation_*` | Collector | Collector | API, Collector | Phase 2 known-at 평가 입력·비교군·판정 snapshot과 SHADOW publication. PUBLIC 전환 전에는 외부 응답에 노출하지 않음 |
| 수동 `policy_events`, 해당 `calendar_items` | API-owned exception | API | API | `ADMIN_MANUAL/POLICY_ANNOUNCEMENT`, `ref_type=POLICY` 범위만 원자적으로 기록 |
| 공고·금리 기반 `calendar_items` | Collector | Collector | API | 원천 데이터의 파생 일정 |
| `retention_policy_state` | Shared policy | migration 초기화, API/Collector retention이 읽음 | API, Collector | 보존기간 적용 기준 |

## `domain_event` 상태 책임

- Collector는 business key, `scheduled_at`, 위치, base score, 일정 revision과 cancellation을 관리한다.
- API는 claim token, worker, lease, retry, next attempt, processed/terminal 상태를 관리한다.
- Collector retention은 완료·취소된 이벤트를 삭제할 수 있지만 API의 digest cursor와 notification 참조 안전 조건을 먼저 읽는다.
- API replay는 실패한 이벤트를 다시 처리 가능 상태로 만들 수 있지만 Collector가 취소한 이벤트를 재활성화하지 않는다.

## 변경 검토 체크리스트

- 새 테이블이나 컬럼의 owner, writer, reader가 이 문서에 추가되었는가?
- 공유 protocol의 상태·컬럼 writer가 `shared-db-protocols.md`에 추가되었는가?
- 공유 테이블 상태 전이가 상대 writer의 컬럼을 덮어쓰지 않는가?
- migration 적용 후 구버전 API와 Collector가 최소 한 릴리스 구간 동안 읽을 수 있는가?
- Collector 테스트가 실제 공공 API 대신 fixture/mock을 사용하는가?
- API와 Collector가 동일 enum/코드 문자열을 `contracts/enums.yaml`과 동기화했는가?
