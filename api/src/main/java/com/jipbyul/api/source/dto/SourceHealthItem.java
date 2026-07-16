package com.jipbyul.api.source.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;

public record SourceHealthItem(
        String sourceCode,
        String name,
        String grade,
        String collectType,
        OffsetDateTime lastSuccessAt,
        OffsetDateTime lastFailureAt,
        String lastFailureReason,
        String lastStatus,
        OffsetDateTime lastPartialAt,
        JsonNode lastFailureScope,
        int recentCollectCount,
        int consecutiveFailureCount,
        long count24h,
        long successRuns24h,
        long partialRuns24h,
        long failedRuns24h,
        boolean displayAvailable) {}
