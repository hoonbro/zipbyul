package com.jipbyul.api.notification;

import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationReplayService {

    private final JdbcClient jdbcClient;

    public NotificationReplayService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional
    public ReplayResult replayEvent(long eventId, String reason) {
        String normalizedReason = requireReason(reason);
        int updated = jdbcClient.sql("""
                UPDATE domain_event
                SET status='NEW', retry_count=0, next_attempt_at=now(), last_error_code=NULL,
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    terminal_at=NULL
                WHERE id=:id AND status='FAILED' AND cancelled_at IS NULL
                """).param("id", eventId).update();
        return audit("DOMAIN_EVENT", eventId, normalizedReason, updated == 1,
                updated == 1 ? "FAILED_TO_NEW" : "NOT_FAILED_OR_MISSING");
    }

    @Transactional
    public ReplayResult replayDelivery(long deliveryId, String reason) {
        String normalizedReason = requireReason(reason);
        int updated = jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status='PENDING', attempt_count=0, next_attempt_at=now(),
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    last_failure_kind=NULL, last_failure_code=NULL, terminal_at=NULL, sent_at=NULL
                FROM user_devices ud
                WHERE nd.id=:id AND nd.status='FAILED'
                  AND nd.device_id=ud.id AND ud.push_enabled=true
                """).param("id", deliveryId).update();
        return audit("DELIVERY", deliveryId, normalizedReason, updated == 1,
                updated == 1 ? "FAILED_TO_PENDING" : "NOT_REPLAYABLE");
    }

    private ReplayResult audit(String type, long id, String reason, boolean accepted, String detail) {
        long auditId = jdbcClient.sql("""
                INSERT INTO notification_replay_audit
                    (target_type, target_id_snapshot, reason, result, result_detail)
                VALUES (:type, :targetId, :reason, :result, :detail)
                RETURNING id
                """)
                .param("type", type)
                .param("targetId", String.valueOf(id))
                .param("reason", reason)
                .param("result", accepted ? "ACCEPTED" : "REJECTED")
                .param("detail", detail)
                .query(Long.class).single();
        return new ReplayResult(auditId, type, id, accepted, detail);
    }

    private String requireReason(String reason) {
        String normalized = Objects.toString(reason, "").trim();
        if (normalized.isBlank() || normalized.length() > 500) {
            throw new IllegalArgumentException("replay reason must be between 1 and 500 characters");
        }
        return normalized;
    }

    public record ReplayResult(long auditId, String targetType, long targetId,
                               boolean accepted, String detail) {}
}
