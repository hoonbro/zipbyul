package com.jipbyul.api.watch.application.api;

public record RegionSummaryItem(
        String regionName,
        String sidoName,
        long announcementCount,
        long deadlineCount,
        long recentTransactionCount) {}
