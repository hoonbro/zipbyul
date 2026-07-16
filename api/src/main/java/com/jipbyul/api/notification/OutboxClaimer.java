package com.jipbyul.api.notification;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 미처리 이벤트를 트랜잭션 안에서 FOR UPDATE SKIP LOCKED로 클레임한다(다중 워커 안전). */
@Service
public class OutboxClaimer {

    private final JdbcClient jdbcClient;
    private final int batchSize;
    private final int maxRetry;
    private final long leaseSeconds;
    private final long backoffInitialSeconds;
    private final long backoffMaxSeconds;
    private final String workerId;

    @Autowired
    public OutboxClaimer(JdbcClient jdbcClient,
                         @Value("${notification.consumer.batch-size:100}") int batchSize,
                         @Value("${notification.consumer.max-retry:5}") int maxRetry,
                         @Value("${notification.consumer.lease:5m}") Duration lease,
                         @Value("${notification.consumer.backoff-initial:30s}") Duration backoffInitial,
                         @Value("${notification.consumer.backoff-max:30m}") Duration backoffMax) {
        this(jdbcClient, batchSize, maxRetry, lease, backoffInitial, backoffMax,
                "event-worker-" + UUID.randomUUID());
    }

    OutboxClaimer(JdbcClient jdbcClient, int batchSize) {
        this(jdbcClient, batchSize, 5, Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(30),
                "test-worker-" + UUID.randomUUID());
    }

    OutboxClaimer(JdbcClient jdbcClient, int batchSize, int maxRetry, Duration lease,
                  Duration backoffInitial, Duration backoffMax, String workerId) {
        this.jdbcClient = jdbcClient;
        this.batchSize = batchSize;
        this.maxRetry = maxRetry;
        this.leaseSeconds = lease.toSeconds();
        this.backoffInitialSeconds = backoffInitial.toSeconds();
        this.backoffMaxSeconds = backoffMax.toSeconds();
        this.workerId = workerId;
    }

    @Transactional
    public List<OutboxEvent> claim() {
        recoverExpiredClaims();

        List<OutboxEvent> events = jdbcClient.sql("""
                SELECT id, event_type, ref_type, ref_id, gu_name, base_score
                FROM domain_event
                WHERE status = 'NEW'
                  AND scheduled_at <= now()
                  AND (next_attempt_at IS NULL OR next_attempt_at <= now())
                ORDER BY created_at, id
                LIMIT :batch
                FOR UPDATE SKIP LOCKED
                """)
                .param("batch", batchSize)
                .query((rs, n) -> new OutboxEvent(
                        rs.getLong("id"), rs.getString("event_type"), rs.getString("ref_type"),
                        rs.getLong("ref_id"), rs.getString("gu_name"), rs.getInt("base_score")))
                .list();

        List<OutboxEvent> claimed = new ArrayList<>(events.size());
        for (OutboxEvent e : events) {
            UUID claimToken = UUID.randomUUID();
            int updated = jdbcClient.sql("""
                    UPDATE domain_event
                    SET status = 'CLAIMED',
                        claim_token = :claimToken,
                        claimed_by = :workerId,
                        claimed_at = now(),
                        lease_expires_at = now() + (:leaseSeconds * interval '1 second'),
                        last_error_code = NULL
                    WHERE id = :id AND status = 'NEW'
                    """)
                    .param("claimToken", claimToken)
                    .param("workerId", workerId)
                    .param("leaseSeconds", leaseSeconds)
                    .param("id", e.id())
                    .update();
            if (updated == 1) {
                claimed.add(new OutboxEvent(e.id(), e.eventType(), e.refType(), e.refId(),
                        e.guName(), e.baseScore(), claimToken));
            }
        }
        return claimed;
    }

    @Transactional
    public boolean markDone(OutboxEvent event) {
        requireClaimToken(event);
        return jdbcClient.sql("""
                UPDATE domain_event
                SET status = 'DONE',
                    processed_at = now(),
                    terminal_at = now(),
                    claim_token = NULL,
                    claimed_by = NULL,
                    claimed_at = NULL,
                    lease_expires_at = NULL,
                    next_attempt_at = NULL,
                    last_error_code = NULL
                WHERE id = :id AND status = 'CLAIMED' AND claim_token = :claimToken
                """)
                .param("id", event.id())
                .param("claimToken", event.claimToken())
                .update() == 1;
    }

    @Transactional
    public boolean markRetry(OutboxEvent event, String errorCode) {
        requireClaimToken(event);
        return jdbcClient.sql("""
                UPDATE domain_event
                SET retry_count = retry_count + 1,
                    status = CASE WHEN retry_count + 1 >= :maxRetry THEN 'FAILED' ELSE 'NEW' END,
                    next_attempt_at = CASE
                        WHEN retry_count + 1 >= :maxRetry THEN NULL
                        ELSE now() + make_interval(secs =>
                            LEAST(:backoffMax, :backoffInitial * power(2, LEAST(retry_count, 20)))
                            * (0.8 + random() * 0.4))
                    END,
                    last_error_code = :errorCode,
                    claim_token = NULL,
                    claimed_by = NULL,
                    claimed_at = NULL,
                    lease_expires_at = NULL,
                    terminal_at = CASE WHEN retry_count + 1 >= :maxRetry THEN now() ELSE NULL END
                WHERE id = :id AND status = 'CLAIMED' AND claim_token = :claimToken
                """)
                .param("maxRetry", maxRetry)
                .param("backoffInitial", backoffInitialSeconds)
                .param("backoffMax", backoffMaxSeconds)
                .param("errorCode", errorCode)
                .param("id", event.id())
                .param("claimToken", event.claimToken())
                .update() == 1;
    }

    private void recoverExpiredClaims() {
        jdbcClient.sql("""
                UPDATE domain_event
                SET retry_count = retry_count + 1,
                    status = CASE WHEN retry_count + 1 >= :maxRetry THEN 'FAILED' ELSE 'NEW' END,
                    next_attempt_at = CASE
                        WHEN retry_count + 1 >= :maxRetry THEN NULL
                        ELSE now() + make_interval(secs =>
                            LEAST(:backoffMax, :backoffInitial * power(2, LEAST(retry_count, 20)))
                            * (0.8 + random() * 0.4))
                    END,
                    last_error_code = 'LEASE_EXPIRED',
                    claim_token = NULL,
                    claimed_by = NULL,
                    claimed_at = NULL,
                    lease_expires_at = NULL,
                    terminal_at = CASE WHEN retry_count + 1 >= :maxRetry THEN now() ELSE NULL END
                WHERE status = 'CLAIMED'
                  AND (lease_expires_at <= now()
                       OR (lease_expires_at IS NULL
                           AND claimed_at <= now() - (:leaseSeconds * interval '1 second')))
                """)
                .param("maxRetry", maxRetry)
                .param("backoffInitial", backoffInitialSeconds)
                .param("backoffMax", backoffMaxSeconds)
                .param("leaseSeconds", leaseSeconds)
                .update();
    }

    private void requireClaimToken(OutboxEvent event) {
        if (event.claimToken() == null) {
            throw new IllegalArgumentException("claimToken is required for event state transition");
        }
    }
}
