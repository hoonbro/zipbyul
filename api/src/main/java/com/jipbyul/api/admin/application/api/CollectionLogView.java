package com.jipbyul.api.admin.application.api;

import java.time.OffsetDateTime;

public record CollectionLogView(
        long id,
        String sourceCode,
        String status,
        String trigger,
        Integer fetchedCount,
        Integer newCount,
        Integer duplicateCount,
        int attemptedCount,
        int succeededCount,
        int failedCount,
        int excludedCount,
        String failureReasonsJson,
        String failureReason,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt) {}
