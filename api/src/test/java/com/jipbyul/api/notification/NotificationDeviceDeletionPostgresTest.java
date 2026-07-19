package com.jipbyul.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationDeviceDeletionPostgresTest extends PostgresIntegrationTestSupport {

    @Test
    void deletingDeviceCancelsPendingDeliveryAndPreservesInboxHistory() {
        UUID userId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users (anonymous_id) VALUES (:id)")
                .param("id", userId).update();
        long eventId = jdbcClient.sql("""
                INSERT INTO domain_event (event_type, ref_type, ref_id, base_score, status)
                VALUES ('MARKET_INDEX_UPDATED', 'MARKET_INDEX', 1, 2, 'DONE') RETURNING id
                """).query(Long.class).single();
        long deviceId = jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, device_token, kind)
                VALUES (:id, :token, 'FCM') RETURNING id
                """).param("id", userId).param("token", "delete-test-" + userId)
                .query(Long.class).single();
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, domain_event_id, dedup_key, title, body)
                VALUES (:userId, :eventId, :dedup, '제목', '본문') RETURNING id
                """).param("userId", userId).param("eventId", eventId)
                .param("dedup", "device-delete-" + userId).query(Long.class).single();
        long deliveryId = jdbcClient.sql("""
                INSERT INTO notification_delivery (inbox_id, device_id, provider, channel, status)
                VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'PENDING') RETURNING id
                """).param("inboxId", inboxId).param("deviceId", deviceId)
                .query(Long.class).single();

        jdbcClient.sql("DELETE FROM user_devices WHERE id=:id").param("id", deviceId).update();
        jdbcClient.sql("DELETE FROM domain_event WHERE id=:id").param("id", eventId).update();

        History history = jdbcClient.sql("""
                SELECT nd.status, nd.device_id, nd.terminal_at IS NOT NULL AS terminal,
                       ni.domain_event_id
                FROM notification_delivery nd
                JOIN notification_inbox ni ON ni.id=nd.inbox_id
                WHERE nd.id=:id
                """).param("id", deliveryId)
                .query((rs, n) -> new History(
                        rs.getString("status"), rs.getObject("device_id", Long.class),
                        rs.getBoolean("terminal"), rs.getObject("domain_event_id", Long.class)))
                .single();

        assertThat(history).isEqualTo(new History("CANCELLED", null, true, null));
    }

    private record History(String status, Long deviceId, boolean terminal, Long eventId) {}
}
