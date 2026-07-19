package com.jipbyul.api.admin.application.api;

import java.time.OffsetDateTime;

public record CollectionJobView(
        long id,
        String source,
        String status,
        OffsetDateTime requestedAt,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        String message,
        String resultJson) {}
