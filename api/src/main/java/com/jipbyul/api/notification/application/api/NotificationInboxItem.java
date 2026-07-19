package com.jipbyul.api.notification.application.api;

import java.time.OffsetDateTime;

public record NotificationInboxItem(
        long id,
        String source,
        Long domainEventId,
        String channel,
        String status,
        Integer finalScore,
        OffsetDateTime occurredAt,
        String title,
        String body,
        String link,
        String refType,
        Long refId,
        String readState,
        OffsetDateTime readAt) {}
