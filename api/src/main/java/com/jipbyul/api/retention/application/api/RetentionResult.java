package com.jipbyul.api.retention.application.api;

import java.time.OffsetDateTime;

public record RetentionResult(
        int deliveries,
        int inboxes,
        int digestRuns,
        int replayAudits,
        long legacyCandidates,
        RetentionWatermark watermark) {

    public int totalDeleted() {
        return deliveries + inboxes + digestRuns + replayAudits;
    }

    public record RetentionWatermark(
            OffsetDateTime oldestDeliveryAt,
            OffsetDateTime oldestInboxAt,
            OffsetDateTime oldestDigestAt,
            OffsetDateTime oldestAuditAt) {}
}
