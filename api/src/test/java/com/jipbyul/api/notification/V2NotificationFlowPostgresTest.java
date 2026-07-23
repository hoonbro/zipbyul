package com.jipbyul.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.notification.application.port.out.PushSender;
import com.jipbyul.api.notification.adapter.out.jdbc.JdbcNotificationInboxStore;
import com.jipbyul.api.notification.application.service.NotificationInboxService;
import com.jipbyul.api.notification.domain.PushResult;
import com.jipbyul.api.notification.domain.PushTarget;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import com.jipbyul.api.user.AnonymousUserService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class V2NotificationFlowPostgresTest extends PostgresIntegrationTestSupport {

    private UUID anonymousId;
    private V2FanoutService fanoutService;

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DROP TRIGGER IF EXISTS reject_fanout_sequence ON notification_fanout_sequence").update();
        jdbcClient.sql("DROP FUNCTION IF EXISTS reject_fanout_sequence_update()").update();
        jdbcClient.sql("DELETE FROM notification_replay_audit").update();
        jdbcClient.sql("DELETE FROM notification_digest_run").update();
        jdbcClient.sql("DELETE FROM notification_digest_cursor").update();
        jdbcClient.sql("DELETE FROM notification_inbox").update();
        jdbcClient.sql("DELETE FROM notification_logs").update();
        jdbcClient.sql("DELETE FROM user_devices").update();
        jdbcClient.sql("DELETE FROM user_watch_regions").update();
        jdbcClient.sql("DELETE FROM user_preferences").update();
        jdbcClient.sql("DELETE FROM anonymous_users").update();
        jdbcClient.sql("DELETE FROM domain_event").update();
        jdbcClient.sql("DELETE FROM real_estate_transactions WHERE dedup_hash LIKE 'v31-notify-%'").update();
        jdbcClient.sql("UPDATE notification_fanout_sequence SET last_value=0").update();

        anonymousId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users (anonymous_id) VALUES (:id)")
                .param("id", anonymousId).update();
        jdbcClient.sql("""
                INSERT INTO user_preferences (anonymous_id, alert_level, interest_types)
                VALUES (:id, 'ALL', ARRAY['HOUSE_PRICE_OUTLOOK']::varchar[])
                """).param("id", anonymousId).update();
        insertDevice("success-token");
        insertDevice("retry-token");

        OutboxClaimer eventClaimer = new OutboxClaimer(jdbcClient, 10);
        NotificationDispatcher dispatcher = new NotificationDispatcher(jdbcClient);
        fanoutService = new V2FanoutService(
                jdbcClient, eventClaimer, dispatcher, new DataSourceTransactionManager(dataSource));
    }

    @Test
    void fanoutCreatesOneInboxAndIndependentDeviceDeliveriesAtomically() {
        long eventId = insertEvent();

        assertThat(fanoutService.runOnce()).isEqualTo(1);

        assertThat(count("notification_inbox")).isEqualTo(1);
        assertThat(count("notification_delivery")).isEqualTo(2);
        assertThat(jdbcClient.sql("SELECT status FROM domain_event WHERE id=:id")
                .param("id", eventId).query(String.class).single()).isEqualTo("DONE");
        assertThat(jdbcClient.sql("SELECT fanout_seq FROM domain_event WHERE id=:id")
                .param("id", eventId).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void failureBeforeSequenceCommitRollsBackInboxAndDelivery() {
        long eventId = insertEvent();
        jdbcClient.sql("""
                CREATE FUNCTION reject_fanout_sequence_update() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'fanout commit failure'; END; $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER reject_fanout_sequence BEFORE UPDATE ON notification_fanout_sequence
                FOR EACH ROW EXECUTE FUNCTION reject_fanout_sequence_update()
                """).update();

        fanoutService.runOnce();

        assertThat(count("notification_inbox")).isZero();
        assertThat(count("notification_delivery")).isZero();
        assertThat(jdbcClient.sql("SELECT status FROM domain_event WHERE id=:id")
                .param("id", eventId).query(String.class).single()).isEqualTo("NEW");
    }

    @Test
    void deliveryResultsRemainIndependentPerDevice() {
        insertEvent();
        fanoutService.runOnce();
        makeDeliveriesDue();
        V2DeliveryClaimer deliveryClaimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));
        PushSender sender = new PushSender() {
            @Override public String channel() { return "FCM"; }
            @Override public boolean isEnabled() { return true; }
            @Override
            public PushResult send(PushTarget target, String title, String body, Map<String, String> data) {
                assertThat(data.get("deliveryId")).isNotBlank();
                assertThat(data.get("link")).isEqualTo("/");
                return "success-token".equals(target.token())
                        ? PushResult.ok() : PushResult.retryable("FCM_UNAVAILABLE");
            }
        };

        assertThat(new V2DeliveryService(deliveryClaimer, List.of(sender)).runOnce()).isEqualTo(2);

        List<String> statuses = jdbcClient.sql("""
                SELECT nd.status FROM notification_delivery nd
                JOIN user_devices ud ON ud.id=nd.device_id
                ORDER BY ud.device_token
                """).query(String.class).list();
        assertThat(statuses).containsExactly("RETRY_WAIT", "SENT");
        assertThat(jdbcClient.sql("SELECT bool_and(push_enabled) FROM user_devices")
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void perDeviceRateLimitCancelsOverflowButKeepsInboxRows() {
        long deviceId = jdbcClient.sql("""
                SELECT id FROM user_devices WHERE device_token='success-token'
                """).query(Long.class).single();
        for (int i = 0; i < 5; i++) {
            long inboxId = jdbcClient.sql("""
                    INSERT INTO notification_inbox
                        (anonymous_id, dedup_key, title, body, link)
                    VALUES (:anonymousId, :dedupKey, '제목', '본문', '/')
                    RETURNING id
                    """)
                    .param("anonymousId", anonymousId)
                    .param("dedupKey", "rate-limit-" + i)
                    .query(Long.class).single();
            jdbcClient.sql("""
                    INSERT INTO notification_delivery
                        (inbox_id, device_id, provider, channel, status, next_attempt_at)
                    VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'PENDING',
                            now() - interval '1 second')
                    """)
                    .param("inboxId", inboxId)
                    .param("deviceId", deviceId)
                    .update();
        }
        V2DeliveryClaimer claimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2), Duration.ofSeconds(30),
                Duration.ofMinutes(30), 3, Duration.ofMinutes(10));

        assertThat(claimer.claim()).hasSize(3);
        assertThat(jdbcClient.sql("""
                SELECT status, count(*) FROM notification_delivery
                GROUP BY status ORDER BY status
                """).query((rs, rowNum) -> rs.getString("status") + "=" + rs.getLong("count"))
                .list()).containsExactly("CANCELLED=2", "CLAIMED=3");
        assertThat(jdbcClient.sql("""
                SELECT count(*) FROM notification_delivery
                WHERE last_failure_code='DEVICE_RATE_LIMIT'
                """).query(Long.class).single()).isEqualTo(2);
        assertThat(count("notification_inbox")).isEqualTo(5);
    }

    @Test
    void eventReachesUserInboxThroughFanoutAndMockProviderDelivery() {
        long eventId = insertEvent();
        PushSender sender = new PushSender() {
            @Override public String channel() { return "FCM"; }
            @Override public boolean isEnabled() { return true; }
            @Override
            public PushResult send(PushTarget target, String title, String body, Map<String, String> data) {
                assertThat(title).isNotBlank();
                assertThat(body).isNotBlank();
                assertThat(data).containsKeys("deliveryId", "link", "refType", "refId");
                assertThat(data.get("link")).isEqualTo("/");
                return PushResult.ok();
            }
        };

        assertThat(fanoutService.runOnce()).isEqualTo(1);
        makeDeliveriesDue();
        V2DeliveryClaimer deliveryClaimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));
        assertThat(new V2DeliveryService(deliveryClaimer, List.of(sender)).runOnce()).isEqualTo(2);

        AnonymousUserService users = new AnonymousUserService(jdbcClient);
        NotificationController controller = new NotificationController(
                new NotificationInboxService(new JdbcNotificationInboxStore(jdbcClient), users));
        var inbox = controller.list(anonymousId, 30);

        assertThat(inbox).hasSize(1);
        assertThat(inbox.get(0).source()).isEqualTo("V2");
        assertThat(inbox.get(0).domainEventId()).isEqualTo(eventId);
        assertThat(inbox.get(0).channel()).isEqualTo("PUSH");
        assertThat(inbox.get(0).status()).isEqualTo("SENT");
        assertThat(inbox.get(0).readState()).isEqualTo("UNREAD");
        assertThat(jdbcClient.sql("SELECT bool_and(status='SENT') FROM notification_delivery")
                .query(Boolean.class).single()).isTrue();

        controller.markRead(anonymousId, inbox.get(0).id());

        var readInbox = controller.list(anonymousId, 30);
        assertThat(readInbox.get(0).readState()).isEqualTo("READ");
        assertThat(readInbox.get(0).readAt()).isNotNull();
    }

    @Test
    void legacyMarginSuffixIsRedactedFromInboxAndClaimedDelivery() {
        long deviceId = jdbcClient.sql("""
                SELECT id FROM user_devices WHERE device_token='success-token'
                """).query(Long.class).single();
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, dedup_key, title, body, link, ref_type, ref_id)
                VALUES (:anonymousId, 'legacy-margin-general',
                        '청계 10차 공고', '청계 10차 공고 — 중구 · 안전마진 높음',
                        '/announcements/10', 'ANNOUNCEMENT', 10)
                RETURNING id
                """).param("anonymousId", anonymousId).query(Long.class).single();
        jdbcClient.sql("""
                INSERT INTO notification_delivery
                    (inbox_id, device_id, provider, channel, status, next_attempt_at)
                VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'PENDING',
                        now() - interval '1 second')
                """).param("inboxId", inboxId).param("deviceId", deviceId).update();

        var inbox = new JdbcNotificationInboxStore(jdbcClient)
                .findByUser(anonymousId, 10);
        V2Delivery delivery = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30))
                .claim().get(0);

        assertThat(inbox).singleElement().satisfies(item -> {
            assertThat(item.title()).isEqualTo("청계 10차 공고");
            assertThat(item.body()).isEqualTo("청계 10차 공고 — 중구");
        });
        assertThat(delivery.title()).isEqualTo("청계 10차 공고");
        assertThat(delivery.body()).isEqualTo("청계 10차 공고 — 중구");
    }

    @Test
    void marginOnlyPendingAndExpiredClaimedDeliveriesAreCancelled() {
        long deviceId = jdbcClient.sql("""
                SELECT id FROM user_devices WHERE device_token='success-token'
                """).query(Long.class).single();
        for (int i = 0; i < 2; i++) {
            long inboxId = jdbcClient.sql("""
                    INSERT INTO notification_inbox
                        (anonymous_id, dedup_key, title, body, link)
                    VALUES (:anonymousId, :dedupKey, '안전마진 알림', '안전 마진 HIGH', '/')
                    RETURNING id
                    """)
                    .param("anonymousId", anonymousId)
                    .param("dedupKey", "legacy-margin-only-" + i)
                    .query(Long.class).single();
            jdbcClient.sql("""
                    INSERT INTO notification_delivery
                        (inbox_id, device_id, provider, channel, status, claim_token,
                         claimed_by, claimed_at, lease_expires_at, next_attempt_at)
                    VALUES (:inboxId, :deviceId, 'FCM', 'PUSH',
                            CASE WHEN :claimed THEN 'CLAIMED' ELSE 'PENDING' END,
                            CASE WHEN :claimed THEN gen_random_uuid() ELSE NULL END,
                            CASE WHEN :claimed THEN 'old-worker' ELSE NULL END,
                            CASE WHEN :claimed THEN now() - interval '3 minutes' ELSE NULL END,
                            CASE WHEN :claimed THEN now() - interval '1 minute' ELSE NULL END,
                            now() - interval '1 second')
                    """)
                    .param("inboxId", inboxId)
                    .param("deviceId", deviceId)
                    .param("claimed", i == 1)
                    .update();
        }

        V2DeliveryClaimer claimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));

        assertThat(claimer.claim()).isEmpty();
        assertThat(jdbcClient.sql("""
                SELECT status, last_failure_code FROM notification_delivery ORDER BY id
                """).query((rs, rowNum) ->
                        rs.getString("status") + ":" + rs.getString("last_failure_code"))
                .list()).containsExactly(
                        "CANCELLED:LEGACY_MARGIN_ONLY",
                        "CANCELLED:LEGACY_MARGIN_ONLY");
    }

    @Test
    void digestUsesCompletedSequenceRangeAndCreatesOneUserDeliverySet() {
        jdbcClient.sql("""
                UPDATE user_preferences
                SET alert_level='DAILY_DIGEST_ONLY', daily_digest_time='00:00'
                WHERE anonymous_id=:id
                """)
                .param("id", anonymousId).update();
        jdbcClient.sql("""
                INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                VALUES (:id, 0)
                """).param("id", anonymousId).update();
        insertEvent();
        fanoutService.runOnce();
        V2DigestService digestService = new V2DigestService(
                jdbcClient,
                new NotificationDispatcher(jdbcClient),
                new ObjectMapper(),
                new DataSourceTransactionManager(dataSource));

        assertThat(digestService.runOnce()).isEqualTo(1);

        assertThat(count("notification_digest_run")).isEqualTo(1);
        assertThat(count("notification_inbox")).isEqualTo(1);
        assertThat(count("notification_delivery")).isEqualTo(2);
        assertThat(jdbcClient.sql("""
                SELECT last_fanout_seq FROM notification_digest_cursor WHERE anonymous_id=:id
                """).param("id", anonymousId).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void eventAndDeliveryReplayAreSeparatedAndAudited() {
        long eventId = insertEvent();
        jdbcClient.sql("""
                UPDATE domain_event SET status='FAILED', terminal_at=now() WHERE id=:id
                """).param("id", eventId).update();
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, domain_event_id, dedup_key, title, body)
                VALUES (:userId, :eventId, 'replay-inbox', '제목', '본문') RETURNING id
                """).param("userId", anonymousId).param("eventId", eventId).query(Long.class).single();
        long deviceId = jdbcClient.sql("""
                SELECT id FROM user_devices WHERE device_token='success-token'
                """).query(Long.class).single();
        long deliveryId = jdbcClient.sql("""
                INSERT INTO notification_delivery
                    (inbox_id, device_id, provider, channel, status, terminal_at)
                VALUES (:inboxId, :deviceId, 'FCM', 'PUSH', 'FAILED', now()) RETURNING id
                """).param("inboxId", inboxId).param("deviceId", deviceId).query(Long.class).single();
        NotificationReplayService replay = new NotificationReplayService(jdbcClient);

        assertThat(replay.replayEvent(eventId, "운영 복구").accepted()).isTrue();
        assertThat(replay.replayDelivery(deliveryId, "기기 단건 복구").accepted()).isTrue();

        assertThat(jdbcClient.sql("SELECT status FROM domain_event WHERE id=:id")
                .param("id", eventId).query(String.class).single()).isEqualTo("NEW");
        assertThat(jdbcClient.sql("SELECT status FROM notification_delivery WHERE id=:id")
                .param("id", deliveryId).query(String.class).single()).isEqualTo("PENDING");
        assertThat(count("notification_replay_audit")).isEqualTo(2);
    }

    @Test
    void cancelledFailedEventCannotBeReplayed() {
        long eventId = insertEvent();
        jdbcClient.sql("""
                UPDATE domain_event
                SET status='FAILED', cancelled_at=now(), cancel_reason='SCHEDULE_REMOVED',
                    terminal_at=now()
                WHERE id=:id
                """).param("id", eventId).update();

        var result = new NotificationReplayService(jdbcClient)
                .replayEvent(eventId, "취소 일정 재처리 방지 확인");

        assertThat(result.accepted()).isFalse();
        assertThat(jdbcClient.sql("SELECT status FROM domain_event WHERE id=:id")
                .param("id", eventId).query(String.class).single()).isEqualTo("FAILED");
    }

    @Test
    void expiredDeliveryLeaseRejectsOldWorkerCompletion() {
        jdbcClient.sql("DELETE FROM user_devices WHERE device_token='retry-token'").update();
        insertEvent();
        fanoutService.runOnce();
        makeDeliveriesDue();
        V2DeliveryClaimer first = new V2DeliveryClaimer(
                jdbcClient, 1, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));
        V2Delivery oldClaim = first.claim().get(0);
        jdbcClient.sql("""
                UPDATE notification_delivery SET lease_expires_at=now() - interval '1 second'
                WHERE id=:id
                """).param("id", oldClaim.id()).update();
        V2DeliveryClaimer second = new V2DeliveryClaimer(
                jdbcClient, 1, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));

        assertThat(second.claim()).isEmpty();
        assertThat(first.complete(oldClaim, PushResult.ok())).isFalse();
        jdbcClient.sql("""
                UPDATE notification_delivery SET next_attempt_at=now() - interval '1 second'
                WHERE id=:id
                """).param("id", oldClaim.id()).update();
        V2Delivery newClaim = second.claim().get(0);

        assertThat(newClaim.claimToken()).isNotEqualTo(oldClaim.claimToken());
        assertThat(first.complete(oldClaim, PushResult.ok())).isFalse();
        assertThat(second.complete(newClaim, PushResult.ok())).isTrue();
    }

    @Test
    void cancelledTransactionEventCompletesWithoutCreatingNotification() {
        configureTransactionAlerts(true);
        insertTransactionEvent(true);

        assertThat(fanoutService.runOnce()).isEqualTo(1);
        assertThat(count("notification_inbox")).isZero();
        assertThat(count("notification_delivery")).isZero();
        assertThat(jdbcClient.sql("SELECT status FROM domain_event ORDER BY id DESC LIMIT 1")
                .query(String.class).single()).isEqualTo("DONE");
    }

    @Test
    void queuedDeliveryIsCancelledWhenSourceTransactionIsCancelled() {
        configureTransactionAlerts(true);
        long transactionId = insertTransactionEvent(false);
        fanoutService.runOnce();
        jdbcClient.sql("""
                UPDATE real_estate_transactions
                SET cancelled=true, source_status='CANCELLED'
                WHERE id=:id
                """).param("id", transactionId).update();

        V2DeliveryClaimer claimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));

        assertThat(claimer.claim()).isEmpty();
        assertThat(jdbcClient.sql("SELECT DISTINCT status FROM notification_delivery")
                .query(String.class).list()).containsExactly("CANCELLED");
    }

    @Test
    void guOnlyTransactionMatchDoesNotCreateImmediateDelivery() {
        configureTransactionAlerts(false);
        insertTransactionEvent(false);

        assertThat(fanoutService.runOnce()).isEqualTo(1);
        assertThat(count("notification_inbox")).isZero();
        assertThat(count("notification_delivery")).isZero();
    }

    @Test
    void monthlyRentTransactionFansOutWithoutNumericTypeCastFailure() {
        configureTransactionAlerts(true);
        long transactionId = insertTransactionEvent(false);
        jdbcClient.sql("""
                UPDATE real_estate_transactions
                SET trade_type='MONTHLY', monthly_rent_manwon=45
                WHERE id=:id
                """).param("id", transactionId).update();

        assertThat(fanoutService.runOnce()).isEqualTo(1);

        assertThat(jdbcClient.sql("SELECT status FROM domain_event ORDER BY id DESC LIMIT 1")
                .query(String.class).single()).isEqualTo("DONE");
        assertThat(jdbcClient.sql("SELECT body FROM notification_inbox")
                .query(String.class).single()).contains("45만");
    }

    @Test
    void cancelledScheduledEventCannotFanOutAfterClaim() {
        long eventId = insertEvent();
        OutboxEvent claimed = new OutboxClaimer(jdbcClient, 1).claim().get(0);
        jdbcClient.sql("""
                UPDATE domain_event
                SET status='CANCELLED', cancelled_at=now(), cancel_reason='SCHEDULE_REMOVED',
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    terminal_at=now()
                WHERE id=:id
                """).param("id", eventId).update();

        fanoutService.fanOut(claimed);

        assertThat(count("notification_inbox")).isZero();
        assertThat(count("notification_delivery")).isZero();
        assertThat(jdbcClient.sql("SELECT status FROM domain_event WHERE id=:id")
                .param("id", eventId).query(String.class).single()).isEqualTo("CANCELLED");
    }

    @Test
    void queuedDeliveryIsCancelledWhenScheduledEventIsCancelled() {
        long eventId = insertEvent();
        fanoutService.runOnce();
        jdbcClient.sql("""
                UPDATE domain_event
                SET status='CANCELLED', cancelled_at=now(), cancel_reason='SCHEDULE_REMOVED',
                    terminal_at=now()
                WHERE id=:id
                """).param("id", eventId).update();
        V2DeliveryClaimer claimer = new V2DeliveryClaimer(
                jdbcClient, 10, 5, Duration.ofMinutes(2),
                Duration.ofSeconds(30), Duration.ofMinutes(30));

        assertThat(claimer.claim()).isEmpty();
        assertThat(jdbcClient.sql("SELECT DISTINCT status FROM notification_delivery")
                .query(String.class).list()).containsExactly("CANCELLED");
    }

    private long insertEvent() {
        return jdbcClient.sql("""
                INSERT INTO domain_event
                    (event_type, ref_type, ref_id, base_score, status, scheduled_at)
                VALUES ('MARKET_INDEX_UPDATED', 'MARKET_INDEX', 1, 4, 'NEW', now())
                RETURNING id
                """).query(Long.class).single();
    }

    private void configureTransactionAlerts(boolean exactBjdMatch) {
        jdbcClient.sql("""
                UPDATE user_preferences
                SET tx_alert_optin=true, interest_types=ARRAY['TRANSACTION']::varchar[]
                WHERE anonymous_id=:id
                """).param("id", anonymousId).update();
        jdbcClient.sql("""
                INSERT INTO user_watch_regions (anonymous_id, gu_name, bjd_code)
                VALUES (:id, '강남구', :bjdCode)
                """)
                .param("id", anonymousId)
                .param("bjdCode", exactBjdMatch ? "1168000000" : null)
                .update();
    }

    private long insertTransactionEvent(boolean cancelled) {
        long transactionId = jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, complex_name, trade_type, area_m2,
                     price_manwon, contract_date, contract_month, dedup_hash,
                     cancelled, source_status)
                VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', '알림아파트', 'SALE',
                        59.67, 100000, current_date, to_char(current_date, 'YYYY-MM'),
                        :dedupHash, :cancelled,
                        CASE WHEN :cancelled THEN 'CANCELLED' ELSE 'ACTIVE' END)
                RETURNING id
                """)
                .param("dedupHash", "v31-notify-" + UUID.randomUUID())
                .param("cancelled", cancelled)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO domain_event
                    (event_type, ref_type, ref_id, gu_name, bjd_code, base_score, status, scheduled_at)
                VALUES ('TRANSACTION_NEW', 'TRANSACTION', :transactionId, '강남구',
                        '1168000000', 2, 'NEW', now())
                """).param("transactionId", transactionId).update();
        return transactionId;
    }

    private void insertDevice(String token) {
        jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, device_token, kind)
                VALUES (:id, :token, 'FCM')
                """).param("id", anonymousId).param("token", token).update();
    }

    private void makeDeliveriesDue() {
        jdbcClient.sql("UPDATE notification_delivery SET next_attempt_at=now() - interval '1 second'")
                .update();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
