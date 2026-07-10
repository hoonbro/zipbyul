package com.jipbyul.api.watch.dto;

public record RegionSummaryItem(
        String regionName,
        String sidoName,
        long announcementCount,
        long deadlineCount,
        long recentTransactionCount) {}
