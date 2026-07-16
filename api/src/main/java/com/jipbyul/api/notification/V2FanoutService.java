package com.jipbyul.api.notification;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** domain_event 한 건을 V2 inbox와 기기별 delivery로 원자적으로 fan-out한다. */
@Service
public class V2FanoutService {

    private static final Logger log = LoggerFactory.getLogger(V2FanoutService.class);

    private final JdbcClient jdbcClient;
    private final OutboxClaimer claimer;
    private final NotificationDispatcher dispatcher;
    private final TransactionTemplate transaction;

    public V2FanoutService(
            JdbcClient jdbcClient,
            OutboxClaimer claimer,
            NotificationDispatcher dispatcher,
            PlatformTransactionManager transactionManager) {
        this.jdbcClient = jdbcClient;
        this.claimer = claimer;
        this.dispatcher = dispatcher;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public int runOnce() {
        List<OutboxEvent> events = claimer.claim();
        for (OutboxEvent event : events) {
            try {
                transaction.executeWithoutResult(status -> fanOut(event));
            } catch (RuntimeException e) {
                log.error("V2 fan-out 실패 event={}", event.id(), e);
                String code = "V2_FANOUT_" + e.getClass().getSimpleName().toUpperCase();
                if (!claimer.markRetry(event, code)) {
                    log.warn("V2 fan-out 재시도 fencing 실패 event={}", event.id());
                }
            }
        }
        return events.size();
    }

    void fanOut(OutboxEvent event) {
        if (!lockDeliverableClaim(event)) {
            return;
        }
        NotificationDispatcher.FanoutPlan plan = dispatcher.planFanout(event);
        for (NotificationDispatcher.FanoutTarget target : plan.targets()) {
            if (target.outcome() != NotificationDispatcher.Outcome.IMMEDIATE) {
                continue;
            }
            long inboxId = upsertInbox(event, plan.context(), target);
            for (NotificationDispatcher.Device device : dispatcher.devices(target.user().anonymousId())) {
                jdbcClient.sql("""
                        INSERT INTO notification_delivery
                            (inbox_id, device_id, provider, channel, status, next_attempt_at)
                        VALUES (:inboxId, :deviceId, :provider, 'PUSH', 'PENDING', :nextAttemptAt)
                        ON CONFLICT (inbox_id, device_id, channel) DO NOTHING
                        """)
                        .param("inboxId", inboxId)
                        .param("deviceId", device.id())
                        .param("provider", device.kind())
                        .param("nextAttemptAt", target.availableAt())
                        .update();
            }
        }

        long fanoutSequence = jdbcClient.sql("""
                UPDATE notification_fanout_sequence
                SET last_value=last_value+1, updated_at=now()
                WHERE singleton_id=1
                RETURNING last_value
                """).query(Long.class).single();

        int completed = jdbcClient.sql("""
                UPDATE domain_event
                SET status='DONE', processed_at=now(), terminal_at=now(), fanout_seq=:fanoutSequence,
                    claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                    next_attempt_at=NULL, last_error_code=NULL
                WHERE id=:id AND status='CLAIMED' AND claim_token=:claimToken
                """)
                .param("fanoutSequence", fanoutSequence)
                .param("id", event.id())
                .param("claimToken", event.claimToken())
                .update();
        if (completed != 1) {
            throw new IllegalStateException("event claim lost before V2 fan-out commit");
        }
    }

    private boolean lockDeliverableClaim(OutboxEvent event) {
        return jdbcClient.sql("""
                SELECT id
                FROM domain_event
                WHERE id=:id AND status='CLAIMED' AND claim_token=:claimToken
                  AND cancelled_at IS NULL AND scheduled_at <= now()
                FOR UPDATE
                """)
                .param("id", event.id())
                .param("claimToken", event.claimToken())
                .query(Long.class)
                .optional()
                .isPresent();
    }

    private long upsertInbox(
            OutboxEvent event,
            NotificationDispatcher.EventContext context,
            NotificationDispatcher.FanoutTarget target) {
        String dedupKey = "event|" + event.id();
        String link = dispatcher.deeplink(event).get("link");
        return jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, domain_event_id, dedup_key, title, body, link, ref_type, ref_id)
                VALUES (:anonymousId, :eventId, :dedupKey, :title, :body, :link, :refType, :refId)
                ON CONFLICT (anonymous_id, dedup_key)
                DO UPDATE SET dedup_key=EXCLUDED.dedup_key
                RETURNING id
                """)
                .param("anonymousId", target.user().anonymousId())
                .param("eventId", event.id())
                .param("dedupKey", dedupKey)
                .param("title", context.title())
                .param("body", context.body())
                .param("link", link)
                .param("refType", event.refType())
                .param("refId", event.refId())
                .query(Long.class)
                .single();
    }
}
