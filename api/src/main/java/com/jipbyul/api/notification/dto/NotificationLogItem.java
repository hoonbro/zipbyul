package com.jipbyul.api.notification.dto;

import java.time.OffsetDateTime;

public record NotificationLogItem(
        long id,
        String source,
        Long domainEventId,
        String channel,
        String status,
        Integer finalScore,
        OffsetDateTime sentAt,
        String title,
        String body,
        String link,
        String refType,
        Long refId,
        String readState,
        OffsetDateTime readAt) {}
