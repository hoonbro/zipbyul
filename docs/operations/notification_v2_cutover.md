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

Phase 0 legacy 안전마진 문구 전환은 먼저 dry-run으로 실제 건수를 확인한다.

```text
scripts/legacy_margin_notification_cutover.sh
```

적용 전 `NOTIFICATION_CONSUMER_ENABLED=false`로 consumer를 중지하고 active claim이 0이 된 것을 dry-run 결과로 확인한다. 그다음 아래 명령으로 margin 전용 미발송 delivery만 취소한다.

```text
scripts/legacy_margin_notification_cutover.sh --apply
```

일반 공고 알림의 저장 원문은 보존한다. 알림함 조회와 delivery claim projection에서 legacy 안전마진 fragment를 제거하므로 별도 inbox를 만들어 중복 노출시키지 않는다.

API/Web 배포 후에는 같은 origin의 공개 경로 네 곳을 확인한다.

```text
scripts/legacy_margin_public_smoke.sh https://beta.example.com
```

이 smoke는 임시 익명 사용자를 만들고 종료 시 삭제한다. 공고 목록·상세·홈 피드·캘린더의 legacy 필드 null, 상세 `margin=null`, `Cache-Control: no-store`, `Deprecation: true`, `Sunset`/`Link` 부재와 청계 10차 `-3.3억` 미노출을 검사한다.

### 2026-07-19 Phase 0 실행 기록

현재 저장소의 Docker Compose origin `http://127.0.0.1:8081`에서 dry-run 결과는 legacy inbox 236건, 관련 delivery 3건 모두 SENT, active claim 0건, 취소 대상 0건이었다. API/Web 이미지를 다시 빌드해 배포한 뒤 `scripts/legacy_margin_public_smoke.sh`가 네 공개 endpoint에서 통과했다.

배포 전부터 열린 브라우저의 구 service worker가 update 대기 상태인 조건에서도 legacy 값이 재노출되지 않았고, 새 버전 적용 뒤 홈·공고 목록·상세·캘린더에서 legacy 안전마진 UI가 제거된 것을 확인했다. 현재 origin에는 별도 외부 CDN이 없어서 nginx 기준으로 HTML과 `sw.js`의 no-cache, hashed asset의 `public, max-age=31536000, immutable`을 확인했다. 새 공개 hostname이나 CDN을 도입하면 같은 origin에서 API smoke와 구 service worker update 시나리오를 다시 실행한다.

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
