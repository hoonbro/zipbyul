package com.jipbyul.api.source.dto;

import java.time.OffsetDateTime;

public record SourceHealthItem(
        String sourceCode,
        String name,
        String grade,
        String collectType,
        OffsetDateTime lastSuccessAt,
        OffsetDateTime lastFailureAt,
        String lastFailureReason,
        int recentCollectCount,
        int consecutiveFailureCount,
        long count24h,
        boolean displayAvailable) {}
