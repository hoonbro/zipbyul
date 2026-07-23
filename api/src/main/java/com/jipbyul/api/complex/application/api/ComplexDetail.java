package com.jipbyul.api.complex.application.api;

import com.jipbyul.api.transaction.application.api.RecentTransactionsResponse;
import java.util.List;

public record ComplexDetail(
        String complexNorm,
        String displayName,
        String guName,
        String dongName,
        Integer buildYear,
        Integer householdCount,
        long recentTransactionCount,
        List<TrendPoint> saleTrend,
        List<BandSummary> bandSummary,
        List<ComplexSearchItem.ActiveAnnouncement> announcements,
        List<RecentTransactionsResponse.Item> recentTransactions) {

    public ComplexDetail withRecentTransactions(List<RecentTransactionsResponse.Item> items) {
        return new ComplexDetail(
                complexNorm,
                displayName,
                guName,
                dongName,
                buildYear,
                householdCount,
                recentTransactionCount,
                saleTrend,
                bandSummary,
                announcements,
                items);
    }

    /** 매매 월별 중위가(평형대별). */
    public record TrendPoint(String areaBand, String month, long medianManwon, long count) {}

    /** 평형대별 매매·전세 최근 중위가 + 전세가율·갭. */
    public record BandSummary(
            String areaBand,
            Long saleMedianManwon,
            Long jeonseMedianManwon,
            Double jeonseRatio,
            Long gapManwon,
            long saleCount,
            long jeonseCount) {}
}
