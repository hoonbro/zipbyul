package com.jipbyul.api.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.notification.domain.NotificationSchedule;
import com.jipbyul.api.common.Times;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 완료된 fanout_seq 범위를 사용자별 하루 한 건의 digest로 집계한다. */
@Service
public class V2DigestService {

    private final JdbcClient jdbcClient;
    private final NotificationDispatcher dispatcher;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;

    public V2DigestService(
            JdbcClient jdbcClient,
            NotificationDispatcher dispatcher,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.jdbcClient = jdbcClient;
        this.dispatcher = dispatcher;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public int runOnce() {
        initializeMissingCursors();
        LocalDate today = Times.today();
        LocalTime now = LocalTime.now(Times.KST);
        List<UUID> dueUsers = jdbcClient.sql("""
                SELECT up.anonymous_id
                FROM user_preferences up
                JOIN anonymous_users au ON au.anonymous_id=up.anonymous_id AND au.status='ACTIVE'
                WHERE up.daily_digest_enabled=true AND up.daily_digest_time <= :now
                  AND NOT EXISTS (
                      SELECT 1 FROM notification_digest_run dr
                      WHERE dr.anonymous_id=up.anonymous_id AND dr.digest_date=:today
                  )
                ORDER BY up.anonymous_id
                """)
                .param("now", now)
                .param("today", today)
                .query(UUID.class).list();
        int generated = 0;
        for (UUID userId : dueUsers) {
            Boolean created = transaction.execute(status -> generate(userId, today));
            if (Boolean.TRUE.equals(created)) {
                generated++;
            }
        }
        return generated;
    }

    public void initializeMissingCursors() {
        jdbcClient.sql("""
                INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                SELECT up.anonymous_id, nfs.last_value
                FROM user_preferences up
                JOIN anonymous_users au ON au.anonymous_id=up.anonymous_id AND au.status='ACTIVE'
                CROSS JOIN notification_fanout_sequence nfs
                WHERE up.daily_digest_enabled=true AND nfs.singleton_id=1
                ON CONFLICT (anonymous_id) DO NOTHING
                """).update();
    }

    private boolean generate(UUID userId, LocalDate digestDate) {
        long fromSequence = jdbcClient.sql("""
                SELECT last_fanout_seq FROM notification_digest_cursor
                WHERE anonymous_id=:userId FOR UPDATE
                """).param("userId", userId).query(Long.class).single();
        long toSequence = jdbcClient.sql("""
                SELECT last_value FROM notification_fanout_sequence WHERE singleton_id=1
                """).query(Long.class).single();

        List<OutboxEvent> events = jdbcClient.sql("""
                SELECT id, event_type, ref_type, ref_id, gu_name, base_score
                FROM domain_event
                WHERE status='DONE' AND fanout_seq > :fromSequence AND fanout_seq <= :toSequence
                ORDER BY fanout_seq
                """)
                .param("fromSequence", fromSequence)
                .param("toSequence", toSequence)
                .query((rs, rowNum) -> new OutboxEvent(
                        rs.getLong("id"), rs.getString("event_type"), rs.getString("ref_type"),
                        rs.getLong("ref_id"), rs.getString("gu_name"), rs.getInt("base_score")))
                .list();

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (OutboxEvent event : events) {
            boolean matched = dispatcher.planFanout(event).targets().stream()
                    .anyMatch(target -> target.user().anonymousId().equals(userId)
                            && target.outcome() == NotificationDispatcher.Outcome.DIGEST
                            && target.user().dailyDigestEnabled());
            if (matched) {
                counts.merge(category(event.eventType()), 1, Integer::sum);
            }
        }

        Long runId = jdbcClient.sql("""
                INSERT INTO notification_digest_run
                    (anonymous_id, digest_date, from_fanout_seq, to_fanout_seq,
                     category_counts, status, completed_at, terminal_at)
                VALUES (:userId, :digestDate, :fromSequence, :toSequence,
                        :counts::jsonb, 'DONE', now(), now())
                ON CONFLICT (anonymous_id, digest_date) DO NOTHING
                RETURNING id
                """)
                .param("userId", userId)
                .param("digestDate", digestDate)
                .param("fromSequence", fromSequence)
                .param("toSequence", toSequence)
                .param("counts", toJson(counts))
                .query(Long.class).optional().orElse(null);
        if (runId == null) {
            return false;
        }

        jdbcClient.sql("""
                UPDATE notification_digest_cursor
                SET last_fanout_seq=:toSequence, updated_at=now()
                WHERE anonymous_id=:userId
                """).param("toSequence", toSequence).param("userId", userId).update();
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        if (total > 0) {
            createDigestInbox(userId, digestDate, counts);
        }
        return true;
    }

    private void createDigestInbox(UUID userId, LocalDate date, Map<String, Integer> counts) {
        String body = counts.entrySet().stream()
                .map(entry -> categoryLabel(entry.getKey()) + " " + entry.getValue())
                .collect(java.util.stream.Collectors.joining(" · "));
        long inboxId = jdbcClient.sql("""
                INSERT INTO notification_inbox
                    (anonymous_id, digest_key, dedup_key, title, body, link)
                VALUES (:userId, :digestKey, :dedupKey, '집별 하루 요약', :body, '/notifications')
                ON CONFLICT (anonymous_id, dedup_key)
                DO UPDATE SET dedup_key=EXCLUDED.dedup_key
                RETURNING id
                """)
                .param("userId", userId)
                .param("digestKey", date.toString())
                .param("dedupKey", "digest|" + date)
                .param("body", body)
                .query(Long.class).single();

        UserSchedule schedule = jdbcClient.sql("""
                SELECT dnd_start, dnd_end FROM user_preferences WHERE anonymous_id=:userId
                """).param("userId", userId)
                .query((rs, rowNum) -> new UserSchedule(
                        rs.getObject("dnd_start", LocalTime.class),
                        rs.getObject("dnd_end", LocalTime.class)))
                .single();
        OffsetDateTime now = OffsetDateTime.now(Times.KST);
        OffsetDateTime availableAt = NotificationSchedule.nextAllowedAt(
                now, schedule.dndStart(), schedule.dndEnd());
        for (NotificationDispatcher.Device device : dispatcher.devices(userId)) {
            jdbcClient.sql("""
                    INSERT INTO notification_delivery
                        (inbox_id, device_id, provider, channel, status, next_attempt_at)
                    VALUES (:inboxId, :deviceId, :provider, 'DIGEST', 'PENDING', :availableAt)
                    ON CONFLICT (inbox_id, device_id, channel) DO NOTHING
                    """)
                    .param("inboxId", inboxId)
                    .param("deviceId", device.id())
                    .param("provider", device.kind())
                    .param("availableAt", availableAt)
                    .update();
        }
    }

    private String toJson(Map<String, Integer> counts) {
        try {
            return objectMapper.writeValueAsString(counts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("digest counts serialization failed", e);
        }
    }

    private String category(String eventType) {
        return switch (eventType) {
            case "ANNOUNCEMENT_NEW" -> "ANNOUNCEMENT";
            case "APPLICATION_DEADLINE" -> "DEADLINE";
            case "TRANSACTION_NEW" -> "TRANSACTION";
            default -> "OTHER";
        };
    }

    private String categoryLabel(String category) {
        return switch (category) {
            case "ANNOUNCEMENT" -> "새 공고";
            case "DEADLINE" -> "마감 임박";
            case "TRANSACTION" -> "새 실거래";
            default -> "기타";
        };
    }

    private record UserSchedule(LocalTime dndStart, LocalTime dndEnd) {}
}
