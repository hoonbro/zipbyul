package com.jipbyul.api.admin.application.api;

import java.time.OffsetDateTime;

public record ManualAnnouncementQueueView(
        long id,
        String status,
        Long announcementId,
        String message,
        OffsetDateTime requestedAt,
        OffsetDateTime processedAt,
        String title,
        String supplyType,
        String guName) {}
