# V34 단지 레지스트리·보존기간 운영

## 배포 순서

1. V34 migration 적용 후 `housing_complex`, trigram index, `retention_policy_state`를 확인한다.
2. Collector를 배포해 실거래 upsert와 같은 트랜잭션에서 단지 레지스트리를 갱신한다.
3. 필요하면 `cd collector && python collect.py --backfill-complexes`로 레지스트리를 재계산한다. 이 작업은 외부 API를 호출하거나 `domain_event`를 만들지 않는다.
4. API와 Web을 배포한다. 검색은 자치구가 필수이며 두 글자 이상, 최대 20건이다.
5. API 보존 작업(03:30) 다음 Collector 보존 작업(03:45)이 실행되는지 로그로 확인한다.

같은 자치구 안에서 이름이 같고 주소로 구분해야 하는 단지는 현재 원천 데이터만으로 안전하게 분리할 수 없다. 주소 식별자가 추가되기 전까지 `(gu_name, complex_norm)` 하나로 취급하며 임의로 분리하지 않는다.

## 레지스트리 확인

```sql
SELECT gu_name, count(*) AS complexes, max(updated_at) AS last_updated
FROM housing_complex
GROUP BY gu_name
ORDER BY gu_name;

EXPLAIN (ANALYZE, BUFFERS)
SELECT id
FROM housing_complex
WHERE gu_name = '강남구' AND display_name ILIKE '%래미안%'
LIMIT 20;
```

검색 계획은 `idx_housing_complex_display_trgm` 또는 `idx_housing_complex_norm_trgm`을 사용해야 한다.

## 보존정책

`retention_policy_state.effective_at`은 V34 배포 시각이다. 자동 삭제는 이 시각 이후 생성된 행에만 적용하고, 이전 행은 로그의 `legacyDryRun` 집계만 확인한다. 이전 행 삭제는 별도 승인 작업이다.

| 소유자 | 데이터 | 기준 | 기간 |
|---|---|---|---:|
| API | terminal delivery | `terminal_at` | 30일 |
| API | inbox | `created_at` | 180일 |
| API | DONE digest run | `created_at` | 30일 |
| API | replay audit | `requested_at` | 180일 |
| Collector | DONE/CANCELLED domain event | `terminal_at` | 90일 |
| Collector | FAILED domain event | `terminal_at` | 180일 |
| Collector | raw payload | `fetched_at` | 120일 |

각 종류는 한 번에 최대 5,000행만 삭제하고 종류 사이에 commit한다. Digest cursor는 삭제하지 않는다. DONE domain event는 활성 digest 사용자의 최소 cursor 이하인 경우에만 삭제하며, legacy `notification_logs`가 참조하는 event도 제외한다. Cursor가 없으면 0으로 간주하고, fan-out보다 24시간 이상 지연되면 Collector가 경고 로그를 남긴다. 각 실행 로그의 삭제량·`legacyDryRun`·`oldest` 값으로 정리량과 최고령 행을 모니터링한다.

수동 점검은 다음 명령으로 한 배치만 실행한다.

```bash
cd collector
python collect.py --retention
```
