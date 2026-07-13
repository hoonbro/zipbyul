package com.jipbyul.api.announcement.dto;

import java.time.OffsetDateTime;

public record AnnouncementSchedule(
        String eventType,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        String label) {}
