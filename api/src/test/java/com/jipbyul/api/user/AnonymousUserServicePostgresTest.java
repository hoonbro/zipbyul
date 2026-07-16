package com.jipbyul.api.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AnonymousUserServicePostgresTest extends PostgresIntegrationTestSupport {

    private AnonymousUserService service;
    private UUID anonymousId;
    private long eventId;

    @BeforeEach
    void setUpUserWithV2NotificationData() {
        service = new AnonymousUserService(jdbcClient);
        anonymousId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users (anonymous_id) VALUES (:id)")
                .param("id", anonymousId).update();
        jdbcClient.sql("INSERT INTO user_preferences (anonymous_id) VALUES (:id)")
                .param("id", anonymousId).update();
        long deviceId = jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, device_token, kind)
                VALUES (:id, :token, 'FCM') RETURNING id
                """)
                .param("id", anonymousId)
                .param("token", "delete-test-" + anonymousId)
                .query(Long.class).single();
        eventId = jdbcClient.sql("""
                INSERT INTO domain_event (event_type, ref_type, ref_id, status)
                VALUES ('ANNOUNCEMENT_NEW', 'ANNOUNCEMENT', 1, 'DONE') RETURNING id
                """).query(Long.class).single();
        jdbcClient.sql("""
                INSERT INTO notification_logs
                    (anonymous_id, domain_event_id, channel, status, dedup_key, sent_at)
                VALUES (:id, :eventId, 'IN_APP', 'SENT', 'legacy-delete-test', now())
                """).param("id", anonymousId).param("eventId", eventId).update();
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, domain_event_id, dedup_key, title, body)
                VALUES (:id, :eventId, 'v2-delete-test', '제목', '본문') RETURNING id
                """).param("id", anonymousId).param("eventId", eventId).query(Long.class).single();
        jdbcClient.sql("""
                INSERT INTO notification_delivery
                    (inbox_id, device_id, provider, channel, status, claim_token,
                     claimed_by, claimed_at, lease_expires_at)
                VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'CLAIMED', :claimToken,
                        'deleting-worker', now(), now() + interval '2 minutes')
                """)
                .param("inboxId", inboxId)
                .param("deviceId", deviceId)
                .param("claimToken", UUID.randomUUID())
                .update();
        jdbcClient.sql("""
                INSERT INTO notification_digest_run
                    (anonymous_id, digest_date, from_fanout_seq, to_fanout_seq, status)
                VALUES (:id, :date, 0, 1, 'PENDING')
                """).param("id", anonymousId).param("date", LocalDate.now()).update();
        jdbcClient.sql("""
                INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                VALUES (:id, 1)
                """).param("id", anonymousId).update();
    }

    @Test
    void previewCountsBothSourcesAndDeleteRemovesAllUserOwnedV2Data() {
        assertThat(service.previewData(anonymousId).notificationCount()).isEqualTo(2);

        service.deleteData(anonymousId);

        assertThat(scalar("SELECT status FROM anonymous_users WHERE anonymous_id=:id", String.class))
                .isEqualTo("DELETED");
        assertThat(count("notification_logs")).isZero();
        assertThat(count("notification_inbox")).isZero();
        assertThat(jdbcClient.sql("SELECT count(*) FROM notification_delivery")
                .query(Long.class).single()).isZero();
        assertThat(count("notification_digest_run")).isZero();
        assertThat(count("notification_digest_cursor")).isZero();
        assertThat(count("user_devices")).isZero();
        assertThat(jdbcClient.sql("SELECT count(*) FROM domain_event WHERE id=:eventId")
                .param("eventId", eventId).query(Long.class).single()).isOne();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table + " WHERE anonymous_id=:id")
                .param("id", anonymousId).query(Long.class).single();
    }

    private <T> T scalar(String sql, Class<T> type) {
        return jdbcClient.sql(sql).param("id", anonymousId).query(type).single();
    }
}
