package com.jipbyul.api.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.retention.adapter.out.jdbc.JdbcRetentionStore;
import com.jipbyul.api.retention.application.service.ApiRetentionService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ApiRetentionServicePostgresTest extends PostgresIntegrationTestSupport {

    private UUID userId;

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DELETE FROM notification_delivery").update();
        jdbcClient.sql("DELETE FROM notification_replay_audit").update();
        jdbcClient.sql("DELETE FROM notification_digest_run").update();
        jdbcClient.sql("DELETE FROM notification_inbox").update();
        jdbcClient.sql("DELETE FROM notification_digest_cursor").update();
        jdbcClient.sql("DELETE FROM notification_logs").update();
        jdbcClient.sql("DELETE FROM user_devices").update();
        jdbcClient.sql("DELETE FROM user_preferences").update();
        jdbcClient.sql("DELETE FROM anonymous_users").update();
        jdbcClient.sql("""
                UPDATE retention_policy_state
                SET effective_at=now()-interval '400 days', updated_at=now()
                WHERE singleton_id=1
                """).update();
        userId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users(anonymous_id) VALUES (:id)")
                .param("id", userId).update();
        jdbcClient.sql("INSERT INTO user_preferences(anonymous_id) VALUES (:id)")
                .param("id", userId).update();
    }

    @AfterEach
    void resetPolicyEffectiveAt() {
        jdbcClient.sql("""
                UPDATE retention_policy_state
                SET effective_at=now(), updated_at=now()
                WHERE singleton_id=1
                """).update();
    }

    @Test
    void deletesEligibleRowsInOwnershipOrderAndKeepsPrePolicyRows() {
        long deviceId = jdbcClient.sql("""
                INSERT INTO user_devices(anonymous_id, device_token, kind)
                VALUES (:id, :token, 'FCM') RETURNING id
                """).param("id", userId).param("token", "retention-" + userId)
                .query(Long.class).single();
        long inboxId = insertInbox("eligible", "200 days");
        jdbcClient.sql("""
                INSERT INTO notification_delivery
                    (inbox_id, device_id, provider, channel, status, created_at,
                     terminal_at, next_attempt_at)
                VALUES (:inbox, :device, 'FCM', 'PUSH', 'SENT',
                        now()-interval '40 days', now()-interval '40 days', now())
                """).param("inbox", inboxId).param("device", deviceId).update();
        jdbcClient.sql("""
                INSERT INTO notification_digest_run
                    (anonymous_id, digest_date, from_fanout_seq, to_fanout_seq,
                     status, created_at, completed_at, terminal_at)
                VALUES (:id, :date, 0, 0, 'DONE', now()-interval '40 days',
                        now()-interval '40 days', now()-interval '40 days')
                """).param("id", userId).param("date", LocalDate.now().minusDays(40)).update();
        jdbcClient.sql("""
                INSERT INTO notification_replay_audit
                    (target_type, target_id_snapshot, reason, requested_at, result)
                VALUES ('DELIVERY', '1', 'retention test', now()-interval '200 days', 'ACCEPTED')
                """).update();
        insertInbox("legacy", "500 days");
        long blockedInboxId = insertInbox("pending-delivery", "200 days");
        jdbcClient.sql("""
                INSERT INTO notification_delivery
                    (inbox_id, device_id, provider, channel, status, next_attempt_at)
                VALUES (:inbox, :device, 'FCM', 'PUSH', 'PENDING', now())
                """).param("inbox", blockedInboxId).param("device", deviceId).update();

        var result = new ApiRetentionService(new JdbcRetentionStore(jdbcClient)).runOnce();

        assertThat(result.deliveries()).isEqualTo(1);
        assertThat(result.inboxes()).isEqualTo(1);
        assertThat(result.digestRuns()).isEqualTo(1);
        assertThat(result.replayAudits()).isEqualTo(1);
        assertThat(result.legacyCandidates()).isEqualTo(1);
        assertThat(jdbcClient.sql("SELECT dedup_key FROM notification_inbox")
                .query(String.class).list()).containsExactlyInAnyOrder("legacy", "pending-delivery");
    }

    private long insertInbox(String key, String age) {
        return jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, dedup_key, title, body, created_at)
                VALUES (:id, :key, '제목', '본문', now()-(CAST(:age AS interval)))
                RETURNING id
                """).param("id", userId).param("key", key).param("age", age)
                .query(Long.class).single();
    }
}
