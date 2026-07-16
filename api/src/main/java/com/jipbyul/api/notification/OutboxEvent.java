package com.jipbyul.api.notification;

import java.util.UUID;

public record OutboxEvent(
        long id,
        String eventType,
        String refType,
        long refId,
        String guName,
        int baseScore,
        UUID claimToken) {

    public OutboxEvent(long id, String eventType, String refType, long refId,
                       String guName, int baseScore) {
        this(id, eventType, refType, refId, guName, baseScore, null);
    }
}
