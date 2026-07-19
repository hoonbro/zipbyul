package com.jipbyul.api.announcement.application.api;

import java.time.OffsetDateTime;

public record AnnouncementSchedule(
        String scheduleType,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        String label) {}
