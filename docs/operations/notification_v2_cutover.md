# 알림 V2 전환·롤백 runbook

알림 V2는 `delivery-v2`, `inbox-read-v2`, `fanout-v2`를 독립적으로 전환한다. V30과 PR4 binary가 적용되기 전에는 어떤 V2 플래그도 켜지 않는다.

## 로컬 E2E 검증

실제 FCM/WebPush 자격 증명이나 외부 provider를 호출하지 않고 PostgreSQL 16에서 이벤트 생성부터
fan-out, 기기별 delivery, 알림함 조회, 읽음 처리까지 검증한다.

```bash
cd api
./gradlew test --no-daemon --tests com.jipbyul.api.notification.V2NotificationFlowPostgresTest
```

테스트의 mock provider는 payload의 `deliveryId`, `link`, `refType`, `refId`를 검증한다. 성공·재시도
기기 결과 분리, lease fencing, 취소 이벤트 억제, digest, replay audit도 같은 suite에서 확인한다.

## 전환 전 확인

다음 조회에서 migration 버전이 30 이상이고 기존 event claim이 없어야 한다.

```sql
SELECT max(version::int) FROM flyway_schema_history WHERE success;
SELECT count(*) FROM domain_event WHERE status = 'CLAIMED';
SELECT status, count(*) FROM domain_event GROUP BY status ORDER BY status;
```

due event나 legacy digest가 남아 있으면 먼저 dry-run으로 범위를 확인한다. 전환 전 backlog는
원본 데이터를 삭제하지 않고 `CANCELLED`/`SKIPPED`로 종료하며, 처리 건수는
`notification_replay_audit`에 남는다.

```bash
./scripts/notification_cutover_backlog.sh
./scripts/notification_cutover_backlog.sh --apply
```

`--apply` 뒤 due event와 legacy pending이 모두 0인지 확인한 다음 V2 fan-out을 활성화한다.

실거래 즉시 알림은 자치구 단위 일치만으로 발송하지 않는다. `tx_alert_optin=true`이면서
관심단지 또는 정확한 법정동 코드가 일치할 때만 즉시 후보가 되고, 그 외 지역 단위 실거래는
하루 요약으로 집계한다. 이 조건은 대량 수집 직후 개별 푸시 폭주를 막는 운영 안전선이다.

지역이 지정된 공고 일정 알림도 관심지역이 일치할 때만 즉시 푸시 후보가 된다. 관심지역이
일치하지 않으면 `REGION_ONLY`는 무시하고, 그 밖의 알림 수준에서는 하루 요약으로 집계한다.

V2 delivery는 단일 기기 기준 10분 동안 최대 3건만 즉시 발송한다. 상한을 넘긴 delivery는
`DEVICE_RATE_LIMIT`으로 취소하지만 inbox 항목은 유지한다. 기본값은
`notification.delivery-v2.rate-limit-max=3`, `notification.delivery-v2.rate-limit-window=10m`이다.

1. `NOTIFICATION_DELIVERY_V2_ENABLED=true`로 배포한다. 아직 V2 queue가 비어 있으므로 legacy 동작은 바뀌지 않는다.
2. `NOTIFICATION_INBOX_READ_V2_ENABLED=true`로 배포한다. legacy 이력과 빈 V2 inbox가 통합 조회되는지 확인한다.
3. 현재 `notification_fanout_sequence.last_value`로 기존 digest 사용자 cursor가 초기화됐는지 확인한다.

```sql
SELECT count(*) AS missing_cursor
FROM user_preferences up
JOIN anonymous_users au ON au.anonymous_id=up.anonymous_id AND au.status='ACTIVE'
LEFT JOIN notification_digest_cursor c ON c.anonymous_id=up.anonymous_id
WHERE up.daily_digest_enabled AND c.anonymous_id IS NULL;
```

4. legacy consumer를 중지하고 `domain_event.status='CLAIMED'`가 0이 될 때까지 기다린다.
5. `NOTIFICATION_FANOUT_V2_ENABLED=true`와 `NOTIFICATION_CONSUMER_ENABLED=true`로 배포한다. 이 설정에서는 legacy `OutboxConsumer`가 생성되지 않고 V2 consumer만 claim한다.

V2 fan-out 전환 뒤에도 `LegacyDeliveryDrainConsumer`는 기존 `notification_logs` queue를 계속 처리한다. 다음 값이 0이 되면 legacy drain 완료로 판단한다.

```sql
SELECT count(*) FROM notification_logs WHERE status IN ('PENDING', 'CLAIMED');
```

## 전환 후 확인

```sql
SELECT status, count(*) FROM notification_delivery GROUP BY status ORDER BY status;
SELECT min(next_attempt_at) FROM notification_delivery
WHERE status IN ('PENDING', 'RETRY_WAIT');
SELECT count(*) FROM domain_event
WHERE status='CLAIMED' AND lease_expires_at < now();
SELECT digest_date, status, count(*)
FROM notification_digest_run
GROUP BY digest_date, status ORDER BY digest_date DESC, status;
```

- `CONFIGURATION` failure가 한 건이라도 생기거나 oldest due age가 10분을 넘으면 전환을 중지한다.
- provider 성공 직후 프로세스가 종료되면 동일 `deliveryId`가 재전송될 수 있다. DB delivery 행은 하나이며 WebPush/FCM Web 알림 tag로 중복 표시를 억제한다.
- 토큰, endpoint, 자격 증명, provider 전체 요청은 로그나 운영 기록에 남기지 않는다.

## 롤백

1. `NOTIFICATION_FANOUT_V2_ENABLED=false`로 V2 fan-out을 먼저 중지한다.
2. V2 delivery를 drain하거나 `NOTIFICATION_DELIVERY_V2_ENABLED=false`로 park한다.
3. `domain_event.status='CLAIMED'`가 0인지 확인하고 legacy consumer를 활성화한다.
4. V2 inbox가 한 건이라도 생성됐다면 `NOTIFICATION_INBOX_READ_V2_ENABLED=true`를 유지한다.
5. V30과 V2 데이터는 삭제하지 않는다. PR4 binary가 rollback floor이며 그 이전 binary로 내리지 않는다.

FAILED event와 FAILED delivery는 운영 콘솔 또는 분리된 내부 재처리 API로만 되돌린다. 사유는 필수이며 `notification_replay_audit`에 결과가 남는다.
