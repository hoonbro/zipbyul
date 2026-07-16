\set ON_ERROR_STOP on

BEGIN;

SELECT event_type, count(*) AS due_event_count
FROM domain_event
WHERE status='NEW'
  AND scheduled_at <= now()
  AND (next_attempt_at IS NULL OR next_attempt_at <= now())
GROUP BY event_type
ORDER BY due_event_count DESC, event_type;

SELECT nl.channel, de.event_type, count(*) AS pending_log_count
FROM notification_logs nl
JOIN domain_event de ON de.id=nl.domain_event_id
WHERE nl.status='PENDING'
GROUP BY nl.channel, de.event_type
ORDER BY pending_log_count DESC, nl.channel, de.event_type;

\if :apply
WITH suppressed_events AS (
    UPDATE domain_event
    SET status='CANCELLED',
        cancelled_at=now(),
        cancel_reason='V2_CUTOVER_BACKLOG_SUPPRESSED',
        terminal_at=now(),
        next_attempt_at=NULL,
        claim_token=NULL,
        claimed_by=NULL,
        claimed_at=NULL,
        lease_expires_at=NULL
    WHERE status='NEW'
      AND scheduled_at <= now()
      AND (next_attempt_at IS NULL OR next_attempt_at <= now())
    RETURNING id
), skipped_legacy_logs AS (
    UPDATE notification_logs nl
    SET status='SKIPPED', available_at=NULL, claimed_at=NULL
    FROM domain_event de
    WHERE nl.domain_event_id=de.id
      AND nl.status='PENDING'
      AND nl.channel='DIGEST'
      AND de.event_type='TRANSACTION_NEW'
    RETURNING nl.id
), counts AS (
    SELECT (SELECT count(*) FROM suppressed_events) AS event_count,
           (SELECT count(*) FROM skipped_legacy_logs) AS legacy_log_count
)
INSERT INTO notification_replay_audit
    (target_type, target_id_snapshot, reason, requested_by, result, result_detail)
SELECT 'CUTOVER_BACKLOG', 'DUE_DOMAIN_EVENT',
       'V2 활성화 전 대량·기한경과 알림 억제', 'notification-cutover-script',
       'APPLIED', 'suppressed_events=' || event_count
FROM counts
UNION ALL
SELECT 'CUTOVER_BACKLOG', 'LEGACY_TRANSACTION_DIGEST',
       'V2 활성화 전 legacy 실거래 digest 폭주 방지', 'notification-cutover-script',
       'APPLIED', 'skipped_logs=' || legacy_log_count
FROM counts
RETURNING target_id_snapshot, result_detail;

SELECT status, count(*) AS remaining_due
FROM domain_event
WHERE status='NEW'
  AND scheduled_at <= now()
  AND (next_attempt_at IS NULL OR next_attempt_at <= now())
GROUP BY status;

SELECT status, count(*) AS remaining_legacy_pending
FROM notification_logs
WHERE status='PENDING'
GROUP BY status;

COMMIT;
\else
ROLLBACK;
\endif
