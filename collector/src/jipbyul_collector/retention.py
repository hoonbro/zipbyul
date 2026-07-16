"""Collector 소유 domain_event·raw_payload 제한 배치 보존 작업."""

import logging
from dataclasses import dataclass
from datetime import datetime

from .common.db import get_conn

logger = logging.getLogger(__name__)
MAX_BATCH_SIZE = 5_000


@dataclass(frozen=True)
class CollectorRetentionResult:
    domain_events: int
    raw_payloads: int
    legacy_candidates: int
    lagging_digest_users: int
    oldest_domain_event_at: datetime | None
    oldest_raw_payload_at: datetime | None


def run_collector_retention(batch_size: int = MAX_BATCH_SIZE) -> CollectorRetentionResult:
    """정책 적용 이후 생성분만 삭제하고 이전 데이터는 count만 반환한다."""
    batch = min(max(batch_size, 1), MAX_BATCH_SIZE)
    with get_conn() as conn:
        events = conn.execute(
            """
            WITH digest_cutoff AS (
                SELECT COALESCE(
                    min(COALESCE(ndc.last_fanout_seq, 0)),
                    (SELECT last_value FROM notification_fanout_sequence WHERE singleton_id=1)
                ) AS seq
                FROM anonymous_users au
                JOIN user_preferences up ON up.anonymous_id=au.anonymous_id
                                            AND up.daily_digest_enabled=true
                LEFT JOIN notification_digest_cursor ndc ON ndc.anonymous_id=au.anonymous_id
                WHERE au.status='ACTIVE'
            ), doomed AS (
                SELECT de.id
                FROM domain_event de
                CROSS JOIN retention_policy_state rp
                CROSS JOIN digest_cutoff dc
                WHERE rp.singleton_id=1
                  AND de.created_at >= rp.effective_at
                  AND de.terminal_at IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM notification_logs nl WHERE nl.domain_event_id=de.id
                  )
                  AND (
                    (de.status IN ('DONE','CANCELLED')
                     AND de.terminal_at < now()-interval '90 days'
                     AND (de.status='CANCELLED'
                          OR (de.fanout_seq IS NOT NULL AND de.fanout_seq <= dc.seq)))
                    OR
                    (de.status='FAILED' AND de.terminal_at < now()-interval '180 days')
                  )
                ORDER BY de.terminal_at, de.id
                LIMIT %s
            )
            DELETE FROM domain_event de USING doomed WHERE de.id=doomed.id
            """,
            (batch,),
        ).rowcount

    with get_conn() as conn:
        raw = conn.execute(
            """
            WITH doomed AS (
                SELECT payload.id
                FROM raw_payload payload
                CROSS JOIN retention_policy_state policy
                WHERE policy.singleton_id=1
                  AND payload.fetched_at >= policy.effective_at
                  AND payload.fetched_at < now()-interval '120 days'
                ORDER BY payload.fetched_at, payload.id
                LIMIT %s
            )
            DELETE FROM raw_payload payload USING doomed WHERE payload.id=doomed.id
            """,
            (batch,),
        ).rowcount

    with get_conn() as conn:
        stats = conn.execute(
            """
            SELECT
              (SELECT count(*) FROM domain_event de CROSS JOIN retention_policy_state rp
               WHERE rp.singleton_id=1 AND de.created_at < rp.effective_at
                 AND de.terminal_at IS NOT NULL
                 AND ((de.status IN ('DONE','CANCELLED')
                       AND de.terminal_at < now()-interval '90 days')
                      OR (de.status='FAILED'
                          AND de.terminal_at < now()-interval '180 days')))
              +
              (SELECT count(*) FROM raw_payload raw CROSS JOIN retention_policy_state rp
               WHERE rp.singleton_id=1 AND raw.fetched_at < rp.effective_at
                 AND raw.fetched_at < now()-interval '120 days') AS legacy_candidates,
              (SELECT count(*)
               FROM anonymous_users au
               JOIN user_preferences up ON up.anonymous_id=au.anonymous_id
                                           AND up.daily_digest_enabled=true
               LEFT JOIN notification_digest_cursor ndc ON ndc.anonymous_id=au.anonymous_id
               CROSS JOIN notification_fanout_sequence nfs
               WHERE au.status='ACTIVE' AND nfs.singleton_id=1
                 AND COALESCE(ndc.last_fanout_seq, 0) < nfs.last_value
                 AND COALESCE(ndc.updated_at, up.updated_at) < now()-interval '24 hours')
                 AS lagging_digest_users,
              (SELECT min(terminal_at) FROM domain_event WHERE terminal_at IS NOT NULL)
                 AS oldest_domain_event_at,
              (SELECT min(fetched_at) FROM raw_payload) AS oldest_raw_payload_at
            """
        ).fetchone()
    result = CollectorRetentionResult(
        domain_events=events,
        raw_payloads=raw,
        legacy_candidates=stats["legacy_candidates"],
        lagging_digest_users=stats["lagging_digest_users"],
        oldest_domain_event_at=stats["oldest_domain_event_at"],
        oldest_raw_payload_at=stats["oldest_raw_payload_at"],
    )
    if result.lagging_digest_users:
        logger.warning("digest cursor 24h 초과 지연 사용자=%d", result.lagging_digest_users)
    logger.info(
        "collector retention event=%d raw=%d legacyDryRun=%d oldestEvent=%s oldestRaw=%s",
        result.domain_events,
        result.raw_payloads,
        result.legacy_candidates,
        result.oldest_domain_event_at,
        result.oldest_raw_payload_at,
    )
    return result
