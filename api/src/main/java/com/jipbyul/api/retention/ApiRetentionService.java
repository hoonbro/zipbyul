package com.jipbyul.api.retention;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** API 소유 알림 데이터의 신규 정책 적용분을 제한 배치로 정리한다. */
@Service
public class ApiRetentionService {

    static final int MAX_BATCH_SIZE = 5_000;

    private final JdbcClient jdbcClient;

    public ApiRetentionService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public RetentionResult runOnce() {
        int deliveries = deleteLimited("""
                SELECT nd.id FROM notification_delivery nd
                CROSS JOIN retention_policy_state rp
                WHERE rp.singleton_id=1 AND nd.terminal_at < now() - interval '30 days'
                  AND nd.created_at >= rp.effective_at
                ORDER BY nd.terminal_at, nd.id LIMIT :batch
                """, "notification_delivery");
        int inboxes = deleteLimited("""
                SELECT ni.id FROM notification_inbox ni
                CROSS JOIN retention_policy_state rp
                WHERE rp.singleton_id=1 AND ni.created_at < now() - interval '180 days'
                  AND ni.created_at >= rp.effective_at
                  AND NOT EXISTS (
                      SELECT 1 FROM notification_delivery nd WHERE nd.inbox_id=ni.id
                  )
                ORDER BY ni.created_at, ni.id LIMIT :batch
                """, "notification_inbox");
        int digestRuns = deleteLimited("""
                SELECT dr.id FROM notification_digest_run dr
                CROSS JOIN retention_policy_state rp
                WHERE rp.singleton_id=1 AND dr.status='DONE'
                  AND dr.created_at < now() - interval '30 days'
                  AND dr.created_at >= rp.effective_at
                ORDER BY dr.created_at, dr.id LIMIT :batch
                """, "notification_digest_run");
        int replayAudits = deleteLimited("""
                SELECT ra.id FROM notification_replay_audit ra
                CROSS JOIN retention_policy_state rp
                WHERE rp.singleton_id=1 AND ra.requested_at < now() - interval '180 days'
                  AND ra.requested_at >= rp.effective_at
                ORDER BY ra.requested_at, ra.id LIMIT :batch
                """, "notification_replay_audit");
        long legacyCandidates = jdbcClient.sql("""
                SELECT
                  (SELECT count(*) FROM notification_delivery nd CROSS JOIN retention_policy_state rp
                   WHERE rp.singleton_id=1 AND nd.terminal_at < now()-interval '30 days'
                     AND nd.created_at < rp.effective_at)
                + (SELECT count(*) FROM notification_inbox ni CROSS JOIN retention_policy_state rp
                   WHERE rp.singleton_id=1 AND ni.created_at < now()-interval '180 days'
                     AND ni.created_at < rp.effective_at)
                + (SELECT count(*) FROM notification_digest_run dr CROSS JOIN retention_policy_state rp
                   WHERE rp.singleton_id=1 AND dr.created_at < now()-interval '30 days'
                     AND dr.created_at < rp.effective_at)
                + (SELECT count(*) FROM notification_replay_audit ra CROSS JOIN retention_policy_state rp
                   WHERE rp.singleton_id=1 AND ra.requested_at < now()-interval '180 days'
                     AND ra.requested_at < rp.effective_at)
                """).query(Long.class).single();
        RetentionWatermark watermark = jdbcClient.sql("""
                SELECT
                  (SELECT min(terminal_at) FROM notification_delivery
                   WHERE terminal_at IS NOT NULL) AS oldest_delivery_at,
                  (SELECT min(created_at) FROM notification_inbox) AS oldest_inbox_at,
                  (SELECT min(created_at) FROM notification_digest_run) AS oldest_digest_at,
                  (SELECT min(requested_at) FROM notification_replay_audit) AS oldest_audit_at
                """).query((rs, rowNum) -> new RetentionWatermark(
                        rs.getObject("oldest_delivery_at", OffsetDateTime.class),
                        rs.getObject("oldest_inbox_at", OffsetDateTime.class),
                        rs.getObject("oldest_digest_at", OffsetDateTime.class),
                        rs.getObject("oldest_audit_at", OffsetDateTime.class)))
                .single();
        return new RetentionResult(
                deliveries, inboxes, digestRuns, replayAudits, legacyCandidates, watermark);
    }

    private int deleteLimited(String selection, String table) {
        return jdbcClient.sql("WITH doomed AS (" + selection + ") DELETE FROM " + table
                        + " target USING doomed WHERE target.id=doomed.id")
                .param("batch", MAX_BATCH_SIZE)
                .update();
    }

    public record RetentionResult(
            int deliveries,
            int inboxes,
            int digestRuns,
            int replayAudits,
            long legacyCandidates,
            RetentionWatermark watermark) {
        public int totalDeleted() {
            return deliveries + inboxes + digestRuns + replayAudits;
        }
    }

    public record RetentionWatermark(
            OffsetDateTime oldestDeliveryAt,
            OffsetDateTime oldestInboxAt,
            OffsetDateTime oldestDigestAt,
            OffsetDateTime oldestAuditAt) {}
}
