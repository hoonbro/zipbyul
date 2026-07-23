package com.jipbyul.api.feed.dto;

import com.jipbyul.api.marketindex.application.api.MarketOutlookCard;
import com.jipbyul.api.transaction.application.api.RecentTransactionsResponse.Item;
import com.jipbyul.api.watch.application.api.RegionSummaryItem;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record FeedHomeResponse(
        LocalDate baseDate,
        UserCard user,
        MarketOutlookCard marketOutlook,
        List<UrgentEvent> urgentEvents,
        List<RegionSummaryItem> regionSummary,
        List<Item> recentTransactions,
        DataFreshness dataFreshness) {

    public record UserCard(UUID anonymousId, List<String> watchRegions, List<String> interestTypes) {}

    /** W1/M2 히어로 카드 — refId 딥링크·원천 분양정보·임대형 보증금/발표일 칩. */
    public record UrgentEvent(
            long eventId,
            long refId,
            String eventType,
            String title,
            String regionName,
            LocalDate eventDate,
            long dDay,
            int baseScore,
            int stars,
            String sourceName,
            String supplyType,
            Boolean priceCap,
            String marginGrade,
            String marginHouseType,
            Long marginManwon,
            Long depositManwon,
            LocalDate winnerAnnounceDate) {}

    public record DataFreshness(
            OffsetDateTime lastSuccessfulCollectAt,
            boolean hasPartialFailure,
            List<String> notices) {}
}
