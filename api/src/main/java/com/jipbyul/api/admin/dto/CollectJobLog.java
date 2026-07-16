package com.jipbyul.api.admin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;

/** 수집 실행 로그 1건(B1 실행 로그 조회) — CRON/MANUAL 트리거·대상·결과·건수. */
public record CollectJobLog(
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
        JsonNode failureReasons,
        String failureReason,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt) {}
