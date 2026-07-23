\set ON_ERROR_STOP on

BEGIN;

SELECT status, count(*) AS delivery_count
FROM notification_delivery nd
JOIN notification_inbox ni ON ni.id=nd.inbox_id
WHERE ni.title ~ '안전[[:space:]]*마진'
   OR ni.body ~ '안전[[:space:]]*마진'
GROUP BY status
ORDER BY status;

SELECT count(*) AS legacy_inbox_count
FROM notification_inbox
WHERE title ~ '안전[[:space:]]*마진'
   OR body ~ '안전[[:space:]]*마진';

SELECT count(*) AS active_claim_count
FROM notification_delivery
WHERE status='CLAIMED'
  AND lease_expires_at > now();

SELECT channel, status, count(*) AS terminal_log_count
FROM notification_logs
GROUP BY channel, status
ORDER BY channel, status;

\if :apply
DO $$
BEGIN
  IF EXISTS (
      SELECT 1
      FROM notification_delivery
      WHERE status='CLAIMED'
        AND lease_expires_at > now()
  ) THEN
    RAISE EXCEPTION
      'active notification_delivery claims remain; stop consumer and drain leases first';
  END IF;
END
$$;

WITH cancelled AS (
    UPDATE notification_delivery nd
    SET status='CANCELLED',
        terminal_at=now(),
        claim_token=NULL,
        claimed_by=NULL,
        claimed_at=NULL,
        lease_expires_at=NULL,
        last_failure_kind='POLICY',
        last_failure_code='LEGACY_MARGIN_ONLY'
    FROM notification_inbox ni
    WHERE nd.inbox_id=ni.id
      AND (
          nd.status IN ('PENDING', 'RETRY_WAIT')
          OR (nd.status='CLAIMED' AND nd.lease_expires_at <= now())
      )
      AND ni.title ~ '^[[:space:]—·-]*안전[[:space:]]*마진'
      AND ni.body ~ '^[[:space:]—·-]*안전[[:space:]]*마진'
    RETURNING nd.id
), audit AS (
    INSERT INTO notification_replay_audit
        (target_type, target_id_snapshot, reason, requested_by, result, result_detail)
    SELECT 'LEGACY_MARGIN_CUTOVER',
           'MARGIN_ONLY_DELIVERY',
           'Phase 0 legacy 안전마진 전용 미발송 알림 취소',
           'legacy-margin-cutover-script',
           'APPLIED',
           'cancelled_deliveries=' || count(*)
    FROM cancelled
    RETURNING result_detail
)
SELECT result_detail FROM audit;

SELECT status, count(*) AS remaining_legacy_delivery_count
FROM notification_delivery nd
JOIN notification_inbox ni ON ni.id=nd.inbox_id
WHERE (ni.title ~ '안전[[:space:]]*마진'
       OR ni.body ~ '안전[[:space:]]*마진')
  AND nd.status IN ('PENDING', 'RETRY_WAIT', 'CLAIMED')
GROUP BY status
ORDER BY status;

COMMIT;
\else
ROLLBACK;
\endif
