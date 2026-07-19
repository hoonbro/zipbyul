# 알림 단일 경로 운영 가이드

알림 V2 전환은 개발 단계에서 완료되었다. API는 `domain_event`를 claim해 `notification_inbox`와 기기별 `notification_delivery`를 만들고, delivery worker가 FCM/WebPush 결과를 claim-token CAS로 반영한다.

## 런타임 설정

- `NOTIFICATION_CONSUMER_ENABLED=true`: fan-out, delivery, digest worker 활성화
- `NOTIFICATION_CONSUMER_ENABLED=false`: 세 worker를 모두 중지
- `notification.consumer.*`: domain event claim batch, lease, retry
- `notification.delivery.*`: 기기별 delivery batch, lease, retry, rate limit
- `notification.digest.*`: digest poll interval

legacy/V2 선택 플래그는 사용하지 않는다. `notification_logs`는 migration 이력을 보존하기 위해 남아 있지만 새 알림의 writer/read 경로로 사용하지 않는다.

## 데이터 흐름

```text
domain_event
→ fan-out claim
→ notification_inbox + notification_delivery
→ delivery claim
→ FCM/WebPush
→ delivery terminal result
```

- fan-out은 inbox·delivery·fanout sequence·event 완료를 한 transaction에서 처리한다.
- provider 호출은 DB transaction 밖에서 실행한다.
- delivery 완료는 claim token fencing으로 오래된 worker의 결과를 거부한다.
- 취소된 일정·취소 거래·삭제된 기기의 pending delivery는 전달 전에 취소한다.
- digest는 완료된 fan-out sequence 범위만 집계한다.

## 점검 SQL

`scripts/notification_cutover_backlog.sh`와 `db/diagnostics/notification_cutover_backlog.sql`은 이름을 유지하지만 현재는 단일 경로 backlog 진단으로 사용한다.

확인 항목:

- claim lease가 만료된 `domain_event`
- 오래된 pending/retry `notification_delivery`
- terminal 상태가 없는 장기 claim
- digest cursor가 완료 fan-out sequence를 초과하지 않는지

## 장애 대응

1. 새 claim을 막으려면 `NOTIFICATION_CONSUMER_ENABLED=false`로 재기동한다.
2. DB 상태와 provider 장애를 구분한다. provider 설정 오류는 retryable transport 오류와 다르게 처리한다.
3. 실패 event와 delivery는 `/internal/notifications/.../replay`를 사용하고 이유를 반드시 기록한다.
4. legacy consumer나 legacy `notification_logs` writer를 다시 활성화하지 않는다.
5. 스키마 rollback은 하지 않으며 V30 이후 migration을 유지한다.
