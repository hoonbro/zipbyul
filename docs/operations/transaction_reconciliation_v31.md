# V31 실거래 취소·중복 식별 전환

V31은 기존 거래를 기본 `ACTIVE`로 보존한 채 원천 snapshot, 동일 fingerprint occurrence,
취소 상태를 additive하게 도입한다. 현재 취소·중복 규칙은 fixture로 확인한
`MOLIT_APT_TRADE`에만 활성화한다.

## 배포 순서

1. V31 migration을 적용한다.
2. `cancelled = false` 필터가 포함된 API와 시장온도 산출 코드를 배포한다.
3. V31 collector를 배포한다.
4. 최근 3개월을 이벤트 없이 재수집한다.

```bash
cd collector
.venv/bin/python collect.py --backfill-tx 3
```

`--backfill-tx`는 adapter의 이벤트 emitter를 no-op으로 전환하므로 기존 거래와 신규
occurrence를 보정해도 `TRANSACTION_NEW`를 발행하지 않는다. 실제 공공 API 호출이므로
운영 자격 증명과 quota를 확인한 승인된 운영 환경에서만 실행한다.

## 전환 확인

```sql
\set backfill_started_at '2026-07-14 12:00:00+09'

SELECT endpoint_code, contract_month, all_pages_succeeded,
       count(*) AS batches, sum(item_count) AS items,
       sum(discrepancy_count) AS discrepancies
FROM transaction_source_snapshot
WHERE collected_at >= now() - interval '1 day'
GROUP BY endpoint_code, contract_month, all_pages_succeeded
ORDER BY endpoint_code, contract_month;

SELECT source_code, source_status, cancelled, count(*)
FROM real_estate_transactions
WHERE contract_date >= current_date - interval '3 months'
GROUP BY source_code, source_status, cancelled
ORDER BY source_code, source_status;

SELECT count(*) AS unexpected_backfill_events
FROM domain_event
WHERE event_type = 'TRANSACTION_NEW'
  AND created_at >= :'backfill_started_at'::timestamptz;
```

`all_pages_succeeded = false`인 batch는 거래 reconciliation을 수행하지 않는다.
`discrepancy_count`는 원천 occurrence가 줄어든 수를 기록할 뿐 자동 취소하지 않는다.
backfill 시작 시각 이후 이벤트가 발견되면 collector를 중지하고 emitter 설정과 실행
명령을 확인한다.

## 롤백

API와 collector만 이전 버전으로 되돌릴 수 있다. V31 컬럼과 snapshot 테이블은 additive라
즉시 제거하지 않는다. 기존 `dedup_hash` unique는 호환을 위해 유지되어 이전 collector도
occurrence 1 행을 계속 멱등 갱신할 수 있다.
