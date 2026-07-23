package com.jipbyul.api.notification;

import com.jipbyul.api.notification.domain.PushOutcome;
import com.jipbyul.api.notification.domain.PushResult;
import com.jipbyul.api.notification.domain.PushTarget;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** V2 delivery의 lease claim과 claim-token CAS 상태 전이를 담당한다. */
@Service
public class V2DeliveryClaimer {

    private final JdbcClient jdbcClient;
    private final int batchSize;
    private final int maxAttempts;
    private final long leaseSeconds;
    private final long backoffInitialSeconds;
    private final long backoffMaxSeconds;
    private final int rateLimitMax;
    private final long rateLimitWindowSeconds;
    private final String workerId = "delivery-worker-" + UUID.randomUUID();

    @Autowired
    public V2DeliveryClaimer(
            JdbcClient jdbcClient,
            @Value("${notification.delivery.batch-size:100}") int batchSize,
            @Value("${notification.delivery.max-attempts:5}") int maxAttempts,
            @Value("${notification.delivery.lease:2m}") Duration lease,
            @Value("${notification.delivery.backoff-initial:30s}") Duration backoffInitial,
            @Value("${notification.delivery.backoff-max:30m}") Duration backoffMax,
            @Value("${notification.delivery.rate-limit-max:3}") int rateLimitMax,
            @Value("${notification.delivery.rate-limit-window:10m}") Duration rateLimitWindow) {
        this.jdbcClient = jdbcClient;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.leaseSeconds = lease.toSeconds();
        this.backoffInitialSeconds = backoffInitial.toSeconds();
        this.backoffMaxSeconds = backoffMax.toSeconds();
        this.rateLimitMax = rateLimitMax;
        this.rateLimitWindowSeconds = rateLimitWindow.toSeconds();
    }

    V2DeliveryClaimer(
            JdbcClient jdbcClient, int batchSize, int maxAttempts, Duration lease,
            Duration backoffInitial, Duration backoffMax) {
        this(jdbcClient, batchSize, maxAttempts, lease, backoffInitial, backoffMax,
                3, Duration.ofMinutes(10));
    }

    @Transactional
    public List<V2Delivery> claim() {
        cancelUndeliverable();
        recoverExpiredClaims();
        cancelRateLimited();
        List<V2Delivery> due = jdbcClient.sql("""
                SELECT nd.id, nd.device_id, nd.provider,
                       ud.kind, ud.device_token, ud.endpoint, ud.p256dh, ud.auth,
                       ni.title, ni.body, ni.link, ni.ref_type, ni.ref_id
                FROM notification_delivery nd
                JOIN notification_inbox ni ON ni.id=nd.inbox_id
                JOIN anonymous_users au ON au.anonymous_id=ni.anonymous_id AND au.status='ACTIVE'
                JOIN user_devices ud ON ud.id=nd.device_id AND ud.push_enabled=true
                WHERE nd.status IN ('PENDING', 'RETRY_WAIT')
                  AND nd.next_attempt_at <= now()
                ORDER BY nd.next_attempt_at, nd.id
                LIMIT :batchSize
                FOR UPDATE OF nd SKIP LOCKED
                """)
                .param("batchSize", batchSize)
                .query((rs, rowNum) -> {
                    String kind = rs.getString("kind");
                    PushTarget target = "WEBPUSH".equals(kind)
                            ? PushTarget.webpush(rs.getString("endpoint"), rs.getString("p256dh"), rs.getString("auth"))
                            : PushTarget.fcm(rs.getString("device_token"));
                    return new V2Delivery(
                            rs.getLong("id"), rs.getLong("device_id"), rs.getString("provider"), target,
                            LegacySafetyMarginText.redactOrDefault(
                                    rs.getString("title"), "공고 소식"),
                            LegacySafetyMarginText.redactOrDefault(
                                    rs.getString("body"), "공고를 확인해 주세요."),
                            rs.getString("link"),
                            rs.getString("ref_type"), (Long) rs.getObject("ref_id"), null);
                })
                .list();

        List<V2Delivery> claimed = new ArrayList<>(due.size());
        for (V2Delivery delivery : due) {
            UUID claimToken = UUID.randomUUID();
            int updated = jdbcClient.sql("""
                    UPDATE notification_delivery
                    SET status='CLAIMED', claim_token=:claimToken, claimed_by=:workerId,
                        claimed_at=now(), lease_expires_at=now() + (:leaseSeconds * interval '1 second')
                    WHERE id=:id AND status IN ('PENDING', 'RETRY_WAIT')
                    """)
                    .param("claimToken", claimToken)
                    .param("workerId", workerId)
                    .param("leaseSeconds", leaseSeconds)
                    .param("id", delivery.id())
                    .update();
            if (updated == 1) {
                claimed.add(new V2Delivery(
                        delivery.id(), delivery.deviceId(), delivery.provider(), delivery.target(),
                        delivery.title(), delivery.body(), delivery.link(), delivery.refType(),
                        delivery.refId(), claimToken));
            }
        }
        return claimed;
    }

    private void cancelRateLimited() {
        jdbcClient.sql("""
                WITH due AS (
                    SELECT nd.id, nd.device_id,
                           row_number() OVER (
                               PARTITION BY nd.device_id ORDER BY nd.next_attempt_at, nd.id
                           ) AS queue_rank,
                           (
                               SELECT count(*)
                               FROM notification_delivery sent
                               WHERE sent.device_id=nd.device_id
                                 AND sent.status='SENT'
                                 AND sent.sent_at >= now() - (:windowSeconds * interval '1 second')
                           ) AS recent_sent
                    FROM notification_delivery nd
                    WHERE nd.status IN ('PENDING', 'RETRY_WAIT')
                      AND nd.next_attempt_at <= now()
                )
                UPDATE notification_delivery nd
                SET status='CANCELLED', terminal_at=now(),
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    last_failure_kind='RATE_LIMIT', last_failure_code='DEVICE_RATE_LIMIT'
                FROM due
                WHERE nd.id=due.id
                  AND due.recent_sent + due.queue_rank > :rateLimitMax
                """)
                .param("windowSeconds", rateLimitWindowSeconds)
                .param("rateLimitMax", rateLimitMax)
                .update();
    }

    @Transactional
    public boolean complete(V2Delivery delivery, PushResult result) {
        int updated;
        if (result.outcome() == PushOutcome.SUCCESS) {
            updated = jdbcClient.sql("""
                    UPDATE notification_delivery
                    SET status='SENT', attempt_count=attempt_count+1, sent_at=now(), terminal_at=now(),
                        claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                        last_failure_kind=NULL, last_failure_code=NULL
                    WHERE id=:id AND status='CLAIMED' AND claim_token=:claimToken
                    """)
                    .param("id", delivery.id())
                    .param("claimToken", delivery.claimToken())
                    .update();
            if (updated == 1) {
                jdbcClient.sql("""
                        UPDATE user_devices SET last_success_at=now(), failure_count=0 WHERE id=:deviceId
                        """).param("deviceId", delivery.deviceId()).update();
            }
            return updated == 1;
        }

        if (result.outcome() == PushOutcome.PERMANENT_DEVICE) {
            updated = jdbcClient.sql("""
                    UPDATE notification_delivery
                    SET status='FAILED', attempt_count=attempt_count+1, terminal_at=now(),
                        claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                        last_failure_kind=:failureKind, last_failure_code=:failureCode
                    WHERE id=:id AND status='CLAIMED' AND claim_token=:claimToken
                    """)
                    .param("failureKind", result.outcome().name())
                    .param("failureCode", result.failureCode())
                    .param("id", delivery.id())
                    .param("claimToken", delivery.claimToken())
                    .update();
            if (updated == 1) {
                jdbcClient.sql("""
                        UPDATE user_devices
                        SET push_enabled=false, failure_count=failure_count+1, last_failure_at=now()
                        WHERE id=:deviceId
                        """).param("deviceId", delivery.deviceId()).update();
            }
            return updated == 1;
        }

        updated = jdbcClient.sql("""
                UPDATE notification_delivery
                SET attempt_count=attempt_count+1,
                    status=CASE WHEN attempt_count+1 >= :maxAttempts THEN 'FAILED' ELSE 'RETRY_WAIT' END,
                    next_attempt_at=CASE
                        WHEN attempt_count+1 >= :maxAttempts THEN next_attempt_at
                        ELSE now() + make_interval(secs =>
                            LEAST(:backoffMax, :backoffInitial * power(2, LEAST(attempt_count, 20)))
                            * (0.8 + random() * 0.4))
                    END,
                    terminal_at=CASE WHEN attempt_count+1 >= :maxAttempts THEN now() ELSE NULL END,
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    last_failure_kind=:failureKind, last_failure_code=:failureCode
                WHERE id=:id AND status='CLAIMED' AND claim_token=:claimToken
                """)
                .param("maxAttempts", maxAttempts)
                .param("backoffInitial", backoffInitialSeconds)
                .param("backoffMax", backoffMaxSeconds)
                .param("failureKind", result.outcome().name())
                .param("failureCode", result.failureCode())
                .param("id", delivery.id())
                .param("claimToken", delivery.claimToken())
                .update();
        return updated == 1;
    }

    private void recoverExpiredClaims() {
        jdbcClient.sql("""
                UPDATE notification_delivery
                SET attempt_count=attempt_count+1,
                    status=CASE WHEN attempt_count+1 >= :maxAttempts THEN 'FAILED' ELSE 'RETRY_WAIT' END,
                    next_attempt_at=CASE
                        WHEN attempt_count+1 >= :maxAttempts THEN next_attempt_at
                        ELSE now() + make_interval(secs =>
                            LEAST(:backoffMax, :backoffInitial * power(2, LEAST(attempt_count, 20)))
                            * (0.8 + random() * 0.4))
                    END,
                    terminal_at=CASE WHEN attempt_count+1 >= :maxAttempts THEN now() ELSE NULL END,
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    last_failure_kind='RETRYABLE', last_failure_code='LEASE_EXPIRED'
                WHERE status='CLAIMED' AND lease_expires_at <= now()
                """)
                .param("maxAttempts", maxAttempts)
                .param("backoffInitial", backoffInitialSeconds)
                .param("backoffMax", backoffMaxSeconds)
                .update();
    }

    private void cancelUndeliverable() {
        jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status='CANCELLED', terminal_at=now(), claim_token=NULL, claimed_by=NULL,
                    claimed_at=NULL, lease_expires_at=NULL,
                    last_failure_kind='POLICY', last_failure_code='LEGACY_MARGIN_ONLY'
                FROM notification_inbox ni
                WHERE nd.inbox_id=ni.id
                  AND (nd.status IN ('PENDING', 'RETRY_WAIT')
                       OR (nd.status='CLAIMED' AND nd.lease_expires_at <= now()))
                  AND ni.title ~ '^[[:space:]—·-]*안전[[:space:]]*마진'
                  AND ni.body ~ '^[[:space:]—·-]*안전[[:space:]]*마진'
                """).update();

        jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status='CANCELLED', terminal_at=now(), claim_token=NULL, claimed_by=NULL,
                    claimed_at=NULL, lease_expires_at=NULL, last_failure_code='SOURCE_CANCELLED'
                FROM notification_inbox ni
                JOIN domain_event de ON de.id=ni.domain_event_id
                WHERE nd.inbox_id=ni.id
                  AND nd.status IN ('PENDING', 'CLAIMED', 'RETRY_WAIT')
                  AND (de.status='CANCELLED' OR de.cancelled_at IS NOT NULL)
                """).update();

        jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status='CANCELLED', terminal_at=now(), claim_token=NULL, claimed_by=NULL,
                    claimed_at=NULL, lease_expires_at=NULL, last_failure_code='SOURCE_CANCELLED'
                FROM notification_inbox ni
                JOIN real_estate_transactions t
                  ON ni.ref_type='TRANSACTION' AND ni.ref_id=t.id
                WHERE nd.inbox_id=ni.id
                  AND nd.status IN ('PENDING', 'CLAIMED', 'RETRY_WAIT')
                  AND t.cancelled=true
                """).update();

        jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status='CANCELLED', terminal_at=now(), claim_token=NULL, claimed_by=NULL,
                    claimed_at=NULL, lease_expires_at=NULL, last_failure_code='TARGET_UNAVAILABLE'
                WHERE nd.status IN ('PENDING', 'CLAIMED', 'RETRY_WAIT')
                  AND NOT EXISTS (
                      SELECT 1
                      FROM notification_inbox ni
                      JOIN anonymous_users au ON au.anonymous_id=ni.anonymous_id AND au.status='ACTIVE'
                      JOIN user_devices ud ON ud.id=nd.device_id AND ud.push_enabled=true
                      WHERE ni.id=nd.inbox_id
                  )
                """).update();
    }
}
