\set ON_ERROR_STOP on
\if :{?strict_freshness}
\else
  \set strict_freshness false
\endif

BEGIN;
SET LOCAL TIME ZONE 'Asia/Seoul';

CREATE TEMP VIEW data_quality_issues AS
SELECT 'ERROR'::text AS severity,
       'COLLECT_COUNT_MISMATCH'::text AS check_code,
       count(*)::bigint AS issue_count,
       'attempted_count가 succeeded_count + failed_count와 다름'::text AS detail
FROM collect_job_log
WHERE attempted_count <> succeeded_count + failed_count
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'COLLECT_STATUS_MISMATCH', count(*),
       'SUCCESS/PARTIAL/FAILED 상태와 성공·실패 scope 수가 맞지 않음'
FROM collect_job_log
WHERE (status = 'SUCCESS' AND failed_count <> 0)
   OR (status = 'PARTIAL' AND NOT (succeeded_count > 0 AND failed_count > 0))
   OR (status = 'FAILED' AND failed_count = 0)
   OR status NOT IN ('SUCCESS', 'PARTIAL', 'FAILED')
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'COLLECT_FAILURE_REASON_MISSING', count(*),
       '실패 scope가 있지만 failure_reasons가 비어 있음'
FROM collect_job_log
WHERE failed_count > 0
  AND jsonb_array_length(failure_reasons) = 0
  AND started_at >= COALESCE((
      SELECT installed_on
      FROM flyway_schema_history
      WHERE version = '32' AND success
      ORDER BY installed_rank DESC
      LIMIT 1
  ), '-infinity'::timestamptz)
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'SOURCE_HEALTH_FLAG_MISMATCH', count(*),
       '연속 실패 3회 기준과 display_available 값이 맞지 않음'
FROM source_health_status
WHERE display_available <> (consecutive_failure_count < 3)
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'ANNOUNCEMENT_DATE_ORDER', count(*),
       '공고 접수 시작일이 종료일보다 늦음'
FROM housing_announcements
WHERE apply_start IS NOT NULL AND apply_end IS NOT NULL AND apply_start > apply_end
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'CALENDAR_ANNOUNCEMENT_ORPHAN', count(*),
       '존재하지 않는 공고를 참조하는 캘린더 항목'
FROM calendar_items ci
LEFT JOIN housing_announcements ha ON ha.id = ci.ref_id
WHERE ci.ref_type = 'ANNOUNCEMENT' AND ha.id IS NULL
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'TRANSACTION_CANCEL_STATE_MISMATCH', count(*),
       'cancelled와 source_status가 서로 다름'
FROM real_estate_transactions
WHERE cancelled <> (source_status = 'CANCELLED')
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'TRANSACTION_EVENT_ORPHAN', count(*),
       '존재하지 않는 실거래를 참조하는 domain_event'
FROM domain_event de
LEFT JOIN real_estate_transactions tx ON tx.id = de.ref_id
WHERE de.ref_type = 'TRANSACTION' AND tx.id IS NULL
HAVING count(*) > 0

UNION ALL
SELECT 'ERROR', 'DELIVERY_STATE_MISMATCH', count(*),
       'V2 delivery 상태와 claim/sent/terminal 시각이 맞지 않음'
FROM notification_delivery
WHERE (status = 'CLAIMED' AND (claim_token IS NULL OR lease_expires_at IS NULL))
   OR (status = 'SENT' AND (sent_at IS NULL OR terminal_at IS NULL))
   OR (status IN ('FAILED', 'CANCELLED') AND terminal_at IS NULL)
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'API_SOURCE_HEALTH_MISSING', count(*),
       '한 번도 health 상태가 기록되지 않은 API 소스'
FROM source_registry sr
LEFT JOIN source_health_status sh ON sh.source_code = sr.source_code
WHERE sr.collect_type = 'API' AND sh.source_code IS NULL
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'API_SOURCE_STALE', count(*),
       '마지막 성공 수집이 없거나 소스별 허용 주기를 초과함'
FROM source_registry sr
LEFT JOIN source_health_status sh ON sh.source_code = sr.source_code
WHERE sr.collect_type = 'API'
  AND (
      sh.last_success_at IS NULL
      OR sh.last_success_at < now() - CASE
          WHEN sr.source_code = 'ECOS' THEN interval '30 hours'
          ELSE interval '15 hours'
      END
  )
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'SOURCE_PARTIAL_OR_FAILED', count(*),
       '최근 수집 상태가 PARTIAL 또는 FAILED'
FROM source_health_status
WHERE last_status IN ('PARTIAL', 'FAILED')
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'SOURCE_DISPLAY_UNAVAILABLE', count(*),
       '연속 실패로 화면 표시가 중단된 소스'
FROM source_health_status
WHERE NOT display_available
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'PUSH_BURST', count(*),
       '최근 10분 동안 기기당 3건을 초과해 발송된 push delivery'
FROM notification_delivery
WHERE status='SENT'
  AND sent_at >= now() - interval '10 minutes'
GROUP BY device_id
HAVING count(*) > 3

UNION ALL
SELECT 'WARN', 'DUE_EVENT_BACKLOG', count(*),
       '10분 이상 처리되지 않은 due domain_event'
FROM domain_event
WHERE status = 'NEW'
  AND scheduled_at <= now() - interval '10 minutes'
  AND COALESCE(next_attempt_at, scheduled_at) <= now() - interval '10 minutes'
HAVING count(*) > 0

UNION ALL
SELECT 'WARN', 'DUE_DELIVERY_BACKLOG', count(*),
       '10분 이상 처리되지 않은 V2 delivery'
FROM notification_delivery
WHERE status IN ('PENDING', 'RETRY_WAIT')
  AND next_attempt_at <= now() - interval '10 minutes'
HAVING count(*) > 0;

SELECT severity, check_code, issue_count, detail
FROM data_quality_issues
ORDER BY CASE severity WHEN 'ERROR' THEN 0 ELSE 1 END, check_code;

SELECT NOT EXISTS (
    SELECT 1 FROM data_quality_issues WHERE severity = 'ERROR'
) AS structural_ok \gset

\if :structural_ok
  \echo 'Data structural checks passed.'
\else
  \echo 'Data structural checks failed.'
  DO $$ BEGIN RAISE EXCEPTION 'data structural checks failed'; END $$;
\endif

\if :strict_freshness
  SELECT NOT EXISTS (
      SELECT 1 FROM data_quality_issues WHERE severity = 'WARN'
  ) AS freshness_ok \gset
  \if :freshness_ok
    \echo 'Strict freshness checks passed.'
  \else
    \echo 'Strict freshness checks failed.'
    DO $$ BEGIN RAISE EXCEPTION 'strict freshness checks failed'; END $$;
  \endif
\endif

ROLLBACK;
