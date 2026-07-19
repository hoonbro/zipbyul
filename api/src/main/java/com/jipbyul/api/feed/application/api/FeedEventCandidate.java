package com.jipbyul.api.feed.application.api;

import java.time.LocalDate;

public record FeedEventCandidate(
        long id,
        long refId,
        String eventType,
        String guName,
        LocalDate eventDate,
        String title,
        String supplyType,
        Boolean priceCap,
        LocalDate winnerAnnounceDate,
        String sourceName) {}
