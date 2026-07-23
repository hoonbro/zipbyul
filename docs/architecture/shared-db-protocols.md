# API–Collector 공유 DB 프로토콜

이 문서는 API와 Collector가 함께 접근하는 PostgreSQL 테이블의 상태 전이와 컬럼 writer를 정의한다. 일반 소유권은 [data-ownership.md](./data-ownership.md), 실제 스키마는 `db/migration/`이 기준이다.

## 결정

- `policy_events`의 `ADMIN_MANUAL/POLICY_ANNOUNCEMENT` 행은 API 직접 쓰기 예외로 유지한다.
  - Collector 런타임은 `policy_events`를 쓰지 않는다.
  - 정책 행과 `calendar_items(ref_type=POLICY)`를 한 트랜잭션에서 즉시 반영해야 한다.
  - 저빈도 운영 입력에 별도 queue와 drain worker를 추가할 실익이 작다.
- API의 정책 upsert는 충돌한 기존 행이 `ADMIN_MANUAL/POLICY_ANNOUNCEMENT`일 때만 갱신한다. 다른 출처와 dedup key가 충돌하면 해당 행을 변경하지 않고 실패한다.
- 수동 공고는 정규화 규칙·이벤트 발행·상세 replace를 Collector 경로와 공유해야 하므로 `manual_announcement_queue`를 유지한다.
- 수동 수집은 실행 주체가 Collector이므로 `collection_job` command queue를 유지한다.
- API와 Collector 사이에 직접 HTTP 호출을 추가하지 않는다.

## `margin_review_command`

### 컬럼 writer

| 컬럼/행 | Writer | 규칙 |
|---|---|---|
| target, payload, idempotency key, requested principal, `status=PENDING` | API | 검증된 JWT `sub`와 issuer를 기록하며 요청 body의 actor를 신뢰하지 않는다. |
| `margin_review_command_approval` | API | 고위험 command는 요청자와 다른 principal만 승인할 수 있다. 기존 approval은 수정·삭제하지 않는다. |
| `status=RUNNING`, claim token, worker, lease, attempt | Collector | `PENDING` 또는 lease가 만료된 `RUNNING`을 claim한다. 고위험 command는 독립 APPROVED 1건과 REJECTED 0건이 필요하다. |
| `margin_review_command_result`, `DONE/FAILED`, 결과·실패 컬럼 | Collector | revision/event와 typed result를 같은 트랜잭션에서 기록한다. |

```text
API:       [new] ──> PENDING ──> approval
Collector:             PENDING ──> RUNNING ──> DONE | FAILED
```

- `ARTIFACT_RETENTION_REVIEW`, `MODEL_APPROVE`, `GLOBAL_PUBLICATION_ENABLE`은 2인 통제다.
- 요청자는 자기 command를 승인할 수 없고 REJECTED가 하나라도 있으면 claim하지 않는다.
- `expected_revision_id`가 현재 revision과 다르면 기존 값을 덮어쓰지 않고 FAILED로 종료한다.
- `PROJECT_COMPLEX_CROSSWALK_REVIEW`는 현재 `UNVERIFIED` leaf revision과 expected revision이 같을 때만 `VERIFIED/REJECTED` 후속 revision을 만들며 기존 revision을 수정하지 않는다.
- identity·가격·artifact 결과는 `margin_review_command_result`의 typed FK가 SSOT다. `result_json`은 설명용이다.
- Phase 1에서는 identity/classification/price/artifact command만 DONE이 가능하다. model/global 결과는 Phase 2의 status/publication event schema가 추가되기 전까지 생성하지 않는다.
- API는 Collector-owned revision, artifact event/current, typed result를 직접 쓰지 않는다.

## `collection_job`

### 컬럼 writer

| 컬럼 | Writer | 규칙 |
|---|---|---|
| `source`, `status=PENDING`, `requested_at` | API | 운영자 요청마다 새 command 행을 생성한다. |
| `status=RUNNING`, `started_at` | Collector | `PENDING` 행을 `FOR UPDATE SKIP LOCKED`로 claim한다. |
| `status=SUCCESS/PARTIAL/FAILED`, `finished_at`, `message`, `result_json` | Collector | 실행 결과를 최종 기록한다. |

```text
API:       [new] ──> PENDING
Collector:             PENDING ──> RUNNING ──> SUCCESS | PARTIAL | FAILED
```

- API는 기존 terminal 행을 재사용하거나 상태를 되돌리지 않는다. 재실행은 새 command를 만든다.
- Collector는 `source`와 `requested_at`을 수정하지 않는다.
- API는 결과 컬럼을 업무 결과로 해석할 뿐 수정하지 않는다.

## `manual_announcement_queue`

### 컬럼 writer

| 컬럼 | Writer | 규칙 |
|---|---|---|
| `payload`, `status=DRAFT/PENDING`, `requested_at` | API | draft 또는 즉시 처리 command를 생성한다. |
| `DRAFT → PENDING` 및 결과 컬럼 초기화 | API | 아직 처리되지 않은 draft만 발행한다. |
| `PENDING → RUNNING` | Collector | `FOR UPDATE SKIP LOCKED`로 한 worker만 claim한다. |
| `RUNNING → DONE/FAILED`, `announcement_id`, `message`, `processed_at` | Collector | 정규화 처리 결과를 기록한다. |

```text
API:       [new] ──> DRAFT ──> PENDING
              └──────────────> PENDING
Collector:                    PENDING ──> RUNNING ──> DONE | FAILED
```

- API는 `RUNNING`, `DONE`, `FAILED` 행을 다시 발행하지 않는다.
- Collector만 `housing_announcements`, `announcement_*`, 공고 기반 `calendar_items`, 해당 `domain_event`를 생성한다.
- `source_ref_id=MANUAL-{queue_id}`를 사용하므로 동일 queue command 재처리는 정규화 경로에서 멱등이어야 한다.

## `domain_event`

### 컬럼 책임

| 책임 | Collector writer | API writer |
|---|---|---|
| business identity | `event_type`, `ref_type`, `ref_id`, `dedup_hash`, `milestone` | 변경하지 않음 |
| source metadata | `gu_name`, `bjd_code`, `base_score`, `scheduled_at` | 읽기만 함 |
| schedule revision | `cancelled_at`, `cancel_reason`, `schedule_revision_count`, `last_schedule_revision_at` | replay 시 `cancelled_at IS NULL`을 확인 |
| delivery claim | 일정 변경으로 claim fencing이 필요할 때만 초기화 | `claim_token`, `claimed_by`, `claimed_at`, `lease_expires_at` |
| retry/delivery result | 일정 취소·재개 시 제한적으로 초기화 | `retry_count`, `next_attempt_at`, `last_error_code`, `processed_at`, `fanout_seq` |
| lifecycle | 일정 생성·정정·취소에 따른 `NEW/CANCELLED` | `NEW → CLAIMED → DONE/FAILED`, `FAILED → NEW` replay |
| retention | terminal 행 삭제 | notification 참조와 cursor를 관리하고 terminal 결과를 기록 |

### 허용 상태 전이

```text
Collector create:       [new] ──> NEW
API delivery:            NEW ──> CLAIMED ──> DONE
                                         └─> NEW | FAILED
API replay:                            FAILED ──> NEW  (cancelled_at IS NULL)
Collector schedule:       NEW | CLAIMED ──> CANCELLED
                         CANCELLED ──> NEW  (유효한 미래 일정 복원)
```

- Collector가 `CLAIMED` 일정을 정정하거나 취소할 때는 행 잠금 이후 claim token을 지워 이전 worker를 fencing한다.
- API 완료는 `status=CLAIMED AND claim_token=:token` CAS가 성공할 때만 가능하다.
- Collector는 `DONE` 행을 재오픈하지 않고 revision 지표만 남긴다.
- Collector retention은 terminal 기간, `notification_logs` 참조, digest cursor 안전 조건을 모두 만족한 행만 삭제한다.

## 정책과 캘린더 partition

| 행 범위 | Writer |
|---|---|
| `policy_events(source_code=ADMIN_MANUAL, event_type=POLICY_ANNOUNCEMENT)` | API |
| `calendar_items(ref_type=POLICY)` 중 위 수동 정책 행 | API |
| `calendar_items(ref_type=ANNOUNCEMENT)` | Collector |
| `policy_events(source_code=BOK_MPC)` 및 해당 seed calendar | Flyway migration |

- API policy upsert의 conflict update에는 `policy_events.source_code='ADMIN_MANUAL'`과 `event_type='POLICY_ANNOUNCEMENT'` 조건이 반드시 있어야 한다.
- Collector 공고 캘린더 동기화의 delete/insert는 `ref_type='ANNOUNCEMENT'`로 제한한다.

## 호환성과 migration 규칙

- 공유 테이블 변경은 nullable 컬럼 또는 안전한 default를 가진 additive migration으로 먼저 배포한다.
- 새 writer가 새 컬럼을 사용하기 전 양쪽 구버전 reader가 해당 컬럼 없이도 동작해야 한다.
- 상태 문자열 제거, 컬럼 `NOT NULL` 강화, rename/drop은 최소 한 호환 릴리스 이후 contract 단계에서 수행한다.
- 구버전 API와 신버전 Collector, 신버전 API와 구버전 Collector 조합에서 기존 상태 전이가 유효해야 한다.
- 기존 migration 파일은 수정하지 않는다.

## 자동 검증

- `contracts/ownership_validator.py`는 런타임 SQL의 테이블 writer를 검사한다.
- API가 Collector 소유 정규화 테이블에 DML을 추가하거나 Collector가 API 소유 테이블에 DML을 추가하면 계약 테스트가 실패한다.
- 정책 conflict guard와 `calendar_items`의 `POLICY/ANNOUNCEMENT` partition도 검사한다.
- 동적 SQL과 migration DML은 정적 검사 범위 밖이므로 코드 리뷰와 PostgreSQL 통합 테스트를 함께 유지한다.
