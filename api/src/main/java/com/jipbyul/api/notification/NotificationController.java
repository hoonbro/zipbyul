package com.jipbyul.api.notification;

import com.jipbyul.api.notification.dto.NotificationLogItem;
import com.jipbyul.api.user.AnonymousUserService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 앱 내 알림함 — notification_logs 조회. */
@RestController
@RequestMapping("/v1/notifications")
public class NotificationController {

    private final JdbcClient jdbcClient;
    private final AnonymousUserService anonymousUserService;
    private final boolean inboxReadV2Enabled;

    public NotificationController(
            JdbcClient jdbcClient,
            AnonymousUserService anonymousUserService,
            @Value("${notification.inbox-read-v2.enabled:false}") boolean inboxReadV2Enabled) {
        this.jdbcClient = jdbcClient;
        this.anonymousUserService = anonymousUserService;
        this.inboxReadV2Enabled = inboxReadV2Enabled;
    }

    @GetMapping
    public List<NotificationLogItem> list(
            @RequestHeader("X-Anonymous-Id") UUID anonymousId,
            @RequestParam(defaultValue = "30") int limit) {
        anonymousUserService.requireActive(anonymousId);
        int bounded = Math.min(Math.max(limit, 1), 100);
        String sql = inboxReadV2Enabled ? """
                SELECT id, source, domain_event_id, channel, status, final_score, occurred_at,
                       title, body, link, ref_type, ref_id, read_state, read_at
                FROM (
                    SELECT nl.id, 'LEGACY'::varchar AS source, nl.domain_event_id,
                           nl.channel, nl.status, nl.final_score, nl.sent_at AS occurred_at,
                           nl.title, nl.body, NULL::varchar AS link, de.ref_type, de.ref_id,
                           NULL::varchar AS read_state, NULL::timestamptz AS read_at
                    FROM notification_logs nl
                    LEFT JOIN domain_event de ON de.id=nl.domain_event_id
                    WHERE nl.anonymous_id=:id AND nl.status IN ('SENT', 'FAILED')
                    UNION ALL
                    SELECT ni.id, 'V2'::varchar AS source, ni.domain_event_id,
                           CASE WHEN EXISTS (
                               SELECT 1 FROM notification_delivery nd
                               WHERE nd.inbox_id=ni.id
                           ) THEN 'PUSH' ELSE 'IN_APP' END AS channel,
                           'SENT'::varchar AS status, NULL::int AS final_score,
                           ni.created_at AS occurred_at, ni.title, ni.body, ni.link,
                           ni.ref_type, ni.ref_id, ni.state AS read_state, ni.read_at
                    FROM notification_inbox ni
                    WHERE ni.anonymous_id=:id
                ) combined
                ORDER BY occurred_at DESC, source DESC, id DESC
                LIMIT :limit
                """ : """
                SELECT id, 'LEGACY'::varchar AS source, domain_event_id, channel, status,
                       final_score, sent_at AS occurred_at, title, body,
                       NULL::varchar AS link, NULL::varchar AS ref_type, NULL::bigint AS ref_id,
                       NULL::varchar AS read_state, NULL::timestamptz AS read_at
                FROM notification_logs
                WHERE anonymous_id=:id AND status IN ('SENT', 'FAILED')
                ORDER BY sent_at DESC, id DESC
                LIMIT :limit
                """;
        return jdbcClient.sql(sql)
                .param("id", anonymousId)
                .param("limit", bounded)
                .query((rs, n) -> new NotificationLogItem(
                        rs.getLong("id"),
                        rs.getString("source"),
                        (Long) rs.getObject("domain_event_id"),
                        rs.getString("channel"),
                        rs.getString("status"),
                        (Integer) rs.getObject("final_score"),
                        rs.getObject("occurred_at", OffsetDateTime.class),
                        rs.getString("title"),
                        rs.getString("body"),
                        rs.getString("link"),
                        rs.getString("ref_type"),
                        (Long) rs.getObject("ref_id"),
                        rs.getString("read_state"),
                        rs.getObject("read_at", OffsetDateTime.class)))
                .list();
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(
            @RequestHeader("X-Anonymous-Id") UUID anonymousId,
            @PathVariable long id) {
        anonymousUserService.requireActive(anonymousId);
        if (!inboxReadV2Enabled) {
            return;
        }
        jdbcClient.sql("""
                UPDATE notification_inbox
                SET state='READ', read_at=COALESCE(read_at, now())
                WHERE id=:id AND anonymous_id=:anonymousId
                """)
                .param("id", id)
                .param("anonymousId", anonymousId)
                .update();
    }
}
