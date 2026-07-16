package com.jipbyul.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.margin.SafetyMarginService;
import com.jipbyul.api.notification.push.PushOutcome;
import com.jipbyul.api.notification.push.PushResult;
import com.jipbyul.api.notification.push.PushSender;
import com.jipbyul.api.notification.push.PushTarget;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** PR 1: 알림 상태 기록과 provider 호출 사이의 현재 실패 동작을 PostgreSQL에서 고정한다. */
class NotificationDispatcherFailureReproductionTest extends PostgresIntegrationTestSupport {

    private UUID anonymousId;
    private long deviceId;

    @BeforeEach
    void resetNotificationState() {
        jdbcClient.sql("DROP TRIGGER IF EXISTS reject_device_success_update ON user_devices").update();
        jdbcClient.sql("DROP FUNCTION IF EXISTS reject_device_success_update()").update();
        jdbcClient.sql("DELETE FROM notification_logs").update();
        jdbcClient.sql("DELETE FROM user_devices").update();
        jdbcClient.sql("DELETE FROM user_watch_complexes").update();
        jdbcClient.sql("DELETE FROM user_watch_regions").update();
        jdbcClient.sql("DELETE FROM user_preferences").update();
        jdbcClient.sql("DELETE FROM anonymous_users").update();
        jdbcClient.sql("DELETE FROM domain_event").update();

        anonymousId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users (anonymous_id) VALUES (:id)")
                .param("id", anonymousId)
                .update();
        jdbcClient.sql("""
                INSERT INTO user_preferences
                    (anonymous_id, alert_level, interest_types, daily_digest_enabled,
                     dnd_start, dnd_end)
                VALUES (:id, 'ALL', ARRAY['HOUSE_PRICE_OUTLOOK']::varchar[], false,
                        NULL, NULL)
                """)
                .param("id", anonymousId)
                .update();
        deviceId = jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, device_token, kind)
                VALUES (:id, 'test-token', 'FCM')
                RETURNING id
                """)
                .param("id", anonymousId)
                .query(Long.class)
                .single();
    }

    @Test
    void crashAfterSentLogInsertMakesRetrySkipProviderCall() {
        FailFirstCallSender sender = new FailFirstCallSender();
        NotificationDispatcher dispatcher = dispatcher(sender);
        long eventId = insertEvent("NEW", 1);

        dispatcher.runOnce();

        assertThat(sender.callCount).isEqualTo(1);
        assertThat(eventStatus(eventId)).isEqualTo("NEW");
        assertThat(notificationStatus(eventId)).isEqualTo("SENT");

        jdbcClient.sql("UPDATE domain_event SET next_attempt_at=now() - interval '1 second' WHERE id=:id")
                .param("id", eventId).update();
        dispatcher.runOnce();

        assertThat(sender.callCount).isEqualTo(1);
        assertThat(eventStatus(eventId)).isEqualTo("DONE");
        assertThat(notificationStatus(eventId)).isEqualTo("SENT");
    }

    @Test
    void databaseFailureAfterProviderSuccessLeavesDeliveryFailedAndNotRetryable() {
        CountingSuccessSender sender = new CountingSuccessSender();
        NotificationDispatcher dispatcher = dispatcher(sender);
        long eventId = insertEvent("DONE", 2);
        insertPendingDelivery(eventId);
        installDeviceSuccessFailureTrigger();

        assertThat(dispatcher.dispatchDue()).isEqualTo(1);

        assertThat(sender.callCount).isEqualTo(1);
        assertThat(notificationStatus(eventId)).isEqualTo("FAILED");

        assertThat(dispatcher.dispatchDue()).isZero();
        assertThat(sender.callCount).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = PushOutcome.class, names = {"RETRYABLE", "CONFIGURATION"})
    void retryableAndConfigurationFailuresDoNotDisableDevice(PushOutcome outcome) {
        AlwaysOutcomeSender sender = new AlwaysOutcomeSender(outcome);
        NotificationDispatcher dispatcher = dispatcher(sender);

        for (int i = 0; i < 3; i++) {
            insertEvent("NEW", 100 + i);
            dispatcher.runOnce();
        }

        DeviceState state = deviceState();
        assertThat(sender.callCount).isEqualTo(3);
        assertThat(state.failureCount()).isZero();
        assertThat(state.pushEnabled()).isTrue();
    }

    @Test
    void permanentDeviceFailureDisablesOnlyThatDevice() {
        AlwaysOutcomeSender sender = new AlwaysOutcomeSender(PushOutcome.PERMANENT_DEVICE);
        NotificationDispatcher dispatcher = dispatcher(sender);

        insertEvent("NEW", 200);
        dispatcher.runOnce();

        DeviceState state = deviceState();
        assertThat(sender.callCount).isEqualTo(1);
        assertThat(state.failureCount()).isEqualTo(1);
        assertThat(state.pushEnabled()).isFalse();
    }

    @Test
    void deletingDeviceCancelsPendingV2DeliveryAndPreservesInboxHistory() {
        long eventId = insertEvent("DONE", 300);
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, domain_event_id, dedup_key, title, body)
                VALUES (:anonymousId, :eventId, 'v2-device-delete', '제목', '본문')
                RETURNING id
                """)
                .param("anonymousId", anonymousId)
                .param("eventId", eventId)
                .query(Long.class)
                .single();
        long deliveryId = jdbcClient.sql("""
                INSERT INTO notification_delivery (inbox_id, device_id, provider, channel, status)
                VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'PENDING')
                RETURNING id
                """)
                .param("inboxId", inboxId)
                .param("deviceId", deviceId)
                .query(Long.class)
                .single();

        jdbcClient.sql("DELETE FROM user_devices WHERE id=:id").param("id", deviceId).update();
        jdbcClient.sql("DELETE FROM domain_event WHERE id=:id").param("id", eventId).update();

        V2History history = jdbcClient.sql("""
                SELECT nd.status, nd.device_id, nd.terminal_at IS NOT NULL AS terminal,
                       ni.domain_event_id
                FROM notification_delivery nd
                JOIN notification_inbox ni ON ni.id=nd.inbox_id
                WHERE nd.id=:id
                """)
                .param("id", deliveryId)
                .query((rs, rowNum) -> new V2History(
                        rs.getString("status"), rs.getObject("device_id", Long.class),
                        rs.getBoolean("terminal"), rs.getObject("domain_event_id", Long.class)))
                .single();
        assertThat(history).isEqualTo(new V2History("CANCELLED", null, true, null));
    }

    private NotificationDispatcher dispatcher(PushSender sender) {
        return new NotificationDispatcher(
                jdbcClient,
                new OutboxClaimer(jdbcClient, 10),
                List.of(sender),
                new SafetyMarginService(jdbcClient));
    }

    private long insertEvent(String status, long refId) {
        return jdbcClient.sql("""
                INSERT INTO domain_event
                    (event_type, ref_type, ref_id, base_score, status, scheduled_at)
                VALUES ('MARKET_INDEX_UPDATED', 'MARKET_INDEX', :refId, 4, :status, now())
                RETURNING id
                """)
                .param("refId", refId)
                .param("status", status)
                .query(Long.class)
                .single();
    }

    private void insertPendingDelivery(long eventId) {
        jdbcClient.sql("""
                INSERT INTO notification_logs
                    (anonymous_id, domain_event_id, channel, status, dedup_key,
                     final_score, available_at, title, body)
                VALUES (:anonymousId, :eventId, 'PUSH', 'PENDING', :dedupKey,
                        4, now() - interval '1 minute', '제목', '본문')
                """)
                .param("anonymousId", anonymousId)
                .param("eventId", eventId)
                .param("dedupKey", "pending-" + eventId)
                .update();
    }

    private void installDeviceSuccessFailureTrigger() {
        jdbcClient.sql("""
                CREATE FUNCTION reject_device_success_update()
                RETURNS trigger
                LANGUAGE plpgsql
                AS $$
                BEGIN
                    IF NEW.last_success_at IS NOT NULL THEN
                        RAISE EXCEPTION 'simulated database failure after provider success';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER reject_device_success_update
                BEFORE UPDATE ON user_devices
                FOR EACH ROW EXECUTE FUNCTION reject_device_success_update()
                """).update();
    }

    private String eventStatus(long eventId) {
        return jdbcClient.sql("SELECT status FROM domain_event WHERE id = :id")
                .param("id", eventId)
                .query(String.class)
                .single();
    }

    private String notificationStatus(long eventId) {
        return jdbcClient.sql("SELECT status FROM notification_logs WHERE domain_event_id = :id")
                .param("id", eventId)
                .query(String.class)
                .single();
    }

    private DeviceState deviceState() {
        return jdbcClient.sql("""
                SELECT failure_count, push_enabled
                FROM user_devices
                WHERE id = :id
                """)
                .param("id", deviceId)
                .query((rs, rowNum) -> new DeviceState(
                        rs.getInt("failure_count"), rs.getBoolean("push_enabled")))
                .single();
    }

    private record DeviceState(int failureCount, boolean pushEnabled) {}

    private record V2History(String status, Long deviceId, boolean terminal, Long domainEventId) {}

    private abstract static class TestSender implements PushSender {
        int callCount;

        @Override
        public String channel() {
            return "FCM";
        }

        @Override
        public boolean isEnabled() {
            return true;
        }
    }

    private static final class FailFirstCallSender extends TestSender {
        @Override
        public PushResult send(PushTarget target, String title, String body, Map<String, String> data) {
            callCount++;
            if (callCount == 1) {
                throw new IllegalStateException("simulated crash after notification log insert");
            }
            return PushResult.ok();
        }
    }

    private static final class CountingSuccessSender extends TestSender {
        @Override
        public PushResult send(PushTarget target, String title, String body, Map<String, String> data) {
            callCount++;
            return PushResult.ok();
        }
    }

    private static final class AlwaysOutcomeSender extends TestSender {
        private final PushOutcome outcome;

        private AlwaysOutcomeSender(PushOutcome outcome) {
            this.outcome = outcome;
        }

        @Override
        public PushResult send(PushTarget target, String title, String body, Map<String, String> data) {
            callCount++;
            return switch (outcome) {
                case SUCCESS -> PushResult.ok();
                case RETRYABLE -> PushResult.retryable("TEST_RETRYABLE");
                case PERMANENT_DEVICE -> PushResult.permanentDevice("TEST_PERMANENT");
                case CONFIGURATION -> PushResult.configuration("TEST_CONFIGURATION");
            };
        }
    }
}
