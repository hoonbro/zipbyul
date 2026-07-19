package com.jipbyul.api.transaction.application.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record RecentTransactionsResponse(List<Item> items, long totalCount, String notice) {

    public record Item(
            long transactionId,
            String regionName,
            String dong,
            String complexName,
            String tradeType,
            BigDecimal areaM2,
            Integer floor,
            Long priceManwon,
            String priceText,
            LocalDate contractDate,
            String contractMonth,
            OffsetDateTime firstSeenAt,
            String sourceName,
            Integer buildYear,
            LocalDate registeredAt,
            String buildingDong,
            String dealingType,
            String jibun,
            BigDecimal landAreaM2,
            Long monthlyRentManwon,
            Long prevPriceManwon,
            Long prevMonthlyRentManwon) {}
}
