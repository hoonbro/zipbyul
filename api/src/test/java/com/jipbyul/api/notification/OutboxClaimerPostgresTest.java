package com.jipbyul.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxClaimerPostgresTest extends PostgresIntegrationTestSupport {

    private OutboxClaimer claimer;

    @BeforeEach
    void resetEvents() {
        jdbcClient.sql("DELETE FROM domain_event").update();
        claimer = new OutboxClaimer(jdbcClient, 10);
    }

    @Test
    void claimsDueNewEventUsingProductionSchema() {
        long eventId = insertEvent("NEW", "now() - interval '1 minute'");

        List<OutboxEvent> claimed = claimer.claim();

        assertThat(claimed).extracting(OutboxEvent::id).containsExactly(eventId);
        assertThat(claimed.get(0).claimToken()).isNotNull();
        assertThat(statusOf(eventId)).isEqualTo("CLAIMED");
    }

    @Test
    void recoversClaimWhoseLeaseHasExpired() {
        long eventId = insertEvent("CLAIMED", "now() - interval '10 minutes'");
        UUID expiredToken = UUID.randomUUID();
        jdbcClient.sql("""
                UPDATE domain_event
                SET claim_token = :claimToken,
                    claimed_by = 'dead-worker',
                    claimed_at = now() - interval '10 minutes',
                    lease_expires_at = now() - interval '5 minutes'
                WHERE id = :id
                """).param("claimToken", expiredToken).param("id", eventId).update();

        List<OutboxEvent> claimed = claimer.claim();

        assertThat(claimed).isEmpty();
        EventState recovered = stateOf(eventId);
        assertThat(recovered.status()).isEqualTo("NEW");
        assertThat(recovered.retryCount()).isEqualTo(1);
        assertThat(recovered.lastErrorCode()).isEqualTo("LEASE_EXPIRED");
        assertThat(recovered.claimToken()).isNull();
        assertThat(claimer.markDone(new OutboxEvent(
                eventId, "ANNOUNCEMENT_NEW", "ANNOUNCEMENT", 1, "마포구", 4, expiredToken)))
                .isFalse();

        jdbcClient.sql("UPDATE domain_event SET next_attempt_at=now() - interval '1 second' WHERE id=:id")
                .param("id", eventId).update();
        OutboxEvent reclaimed = claimer.claim().get(0);

        assertThat(reclaimed.claimToken()).isNotEqualTo(expiredToken);
        assertThat(claimer.markDone(new OutboxEvent(
                eventId, "ANNOUNCEMENT_NEW", "ANNOUNCEMENT", 1, "마포구", 4, expiredToken)))
                .isFalse();
        assertThat(claimer.markDone(reclaimed)).isTrue();
        assertThat(statusOf(eventId)).isEqualTo("DONE");
    }

    @Test
    void concurrentWorkersDoNotClaimSameEvent() throws Exception {
        long eventId = insertEvent("NEW", "now() - interval '1 minute'");
        OutboxClaimer first = testClaimer("worker-1");
        OutboxClaimer second = testClaimer("worker-2");
        TransactionTemplate transaction = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<List<OutboxEvent>> firstResult = executor.submit(() -> {
                ready.countDown();
                start.await();
                return transaction.execute(status -> first.claim());
            });
            Future<List<OutboxEvent>> secondResult = executor.submit(() -> {
                ready.countDown();
                start.await();
                return transaction.execute(status -> second.claim());
            });
            ready.await();
            start.countDown();

            List<OutboxEvent> allClaimed = new java.util.ArrayList<>(firstResult.get());
            allClaimed.addAll(secondResult.get());
            assertThat(allClaimed).extracting(OutboxEvent::id).containsExactly(eventId);
            assertThat(allClaimed.get(0).claimToken()).isNotNull();
        }
    }

    @Test
    void leaseExpiryAtMaxAttemptBecomesTerminalFailure() {
        long eventId = insertEvent("CLAIMED", "now() - interval '10 minutes'");
        jdbcClient.sql("""
                UPDATE domain_event
                SET retry_count=4,
                    claim_token=:claimToken,
                    claimed_at=now() - interval '10 minutes',
                    lease_expires_at=now() - interval '1 minute'
                WHERE id=:id
                """)
                .param("claimToken", UUID.randomUUID())
                .param("id", eventId)
                .update();

        assertThat(claimer.claim()).isEmpty();

        EventState state = stateOf(eventId);
        assertThat(state.status()).isEqualTo("FAILED");
        assertThat(state.retryCount()).isEqualTo(5);
        assertThat(jdbcClient.sql("SELECT terminal_at IS NOT NULL FROM domain_event WHERE id=:id")
                .param("id", eventId).query(Boolean.class).single()).isTrue();
    }

    private long insertEvent(String status, String scheduledAtExpression) {
        return jdbcClient.sql("""
                INSERT INTO domain_event
                    (event_type, ref_type, ref_id, gu_name, base_score, status, scheduled_at)
                VALUES ('ANNOUNCEMENT_NEW', 'ANNOUNCEMENT', 1, '마포구', 4, :status,
                        %s)
                RETURNING id
                """.formatted(scheduledAtExpression))
                .param("status", status)
                .query(Long.class)
                .single();
    }

    private String statusOf(long eventId) {
        return jdbcClient.sql("SELECT status FROM domain_event WHERE id = :id")
                .param("id", eventId)
                .query(String.class)
                .single();
    }

    private EventState stateOf(long eventId) {
        return jdbcClient.sql("""
                SELECT status, retry_count, last_error_code, claim_token
                FROM domain_event WHERE id = :id
                """)
                .param("id", eventId)
                .query((rs, rowNum) -> new EventState(
                        rs.getString("status"), rs.getInt("retry_count"),
                        rs.getString("last_error_code"), rs.getObject("claim_token", UUID.class)))
                .single();
    }

    private OutboxClaimer testClaimer(String workerId) {
        return new OutboxClaimer(jdbcClient, 10, 5, Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(30), workerId);
    }

    private record EventState(String status, int retryCount, String lastErrorCode, UUID claimToken) {}
}
