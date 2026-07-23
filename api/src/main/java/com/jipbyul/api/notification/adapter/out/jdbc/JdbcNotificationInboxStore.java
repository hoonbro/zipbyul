package com.jipbyul.api.notification.adapter.out.jdbc;

import com.jipbyul.api.notification.LegacySafetyMarginText;
import com.jipbyul.api.notification.application.api.NotificationInboxItem;
import com.jipbyul.api.notification.application.port.out.NotificationInboxStore;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcNotificationInboxStore implements NotificationInboxStore {
    private final JdbcClient jdbcClient;

    public JdbcNotificationInboxStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<NotificationInboxItem> findByUser(UUID anonymousId, int limit) {
        return jdbcClient.sql("""
                SELECT ni.id, 'V2'::varchar AS source, ni.domain_event_id,
                       CASE WHEN EXISTS (
                           SELECT 1 FROM notification_delivery nd WHERE nd.inbox_id=ni.id
                       ) THEN 'PUSH' ELSE 'IN_APP' END AS channel,
                       'SENT'::varchar AS status, NULL::int AS final_score,
                       ni.created_at AS occurred_at, ni.title, ni.body, ni.link,
                       ni.ref_type, ni.ref_id, ni.state AS read_state, ni.read_at
                FROM notification_inbox ni
                WHERE ni.anonymous_id=:id
                ORDER BY ni.created_at DESC, ni.id DESC
                LIMIT :limit
                """).param("id", anonymousId).param("limit", limit)
                .query((rs, n) -> new NotificationInboxItem(
                        rs.getLong("id"), rs.getString("source"),
                        rs.getObject("domain_event_id", Long.class), rs.getString("channel"),
                        rs.getString("status"), rs.getObject("final_score", Integer.class),
                        rs.getObject("occurred_at", OffsetDateTime.class),
                        LegacySafetyMarginText.redactOrDefault(
                                rs.getString("title"), "공고 소식"),
                        LegacySafetyMarginText.redactOrDefault(
                                rs.getString("body"), "공고를 확인해 주세요."),
                        rs.getString("link"), rs.getString("ref_type"),
                        rs.getObject("ref_id", Long.class), rs.getString("read_state"),
                        rs.getObject("read_at", OffsetDateTime.class)))
                .list();
    }

    @Override
    public void markRead(UUID anonymousId, long inboxId) {
        jdbcClient.sql("""
                UPDATE notification_inbox
                SET state='READ', read_at=COALESCE(read_at, now())
                WHERE id=:id AND anonymous_id=:anonymousId
                """).param("id", inboxId).param("anonymousId", anonymousId).update();
    }
}
