package com.jipbyul.api.source.application.api;

import java.time.OffsetDateTime;

public record SourceHealthView(
        String sourceCode, String name, String grade, String collectType,
        OffsetDateTime lastSuccessAt, OffsetDateTime lastFailureAt, String lastFailureReason,
        String lastStatus, OffsetDateTime lastPartialAt, String lastFailureScope,
        int recentCollectCount, int consecutiveFailureCount, long count24h,
        long successRuns24h, long partialRuns24h, long failedRuns24h, boolean displayAvailable) {}
