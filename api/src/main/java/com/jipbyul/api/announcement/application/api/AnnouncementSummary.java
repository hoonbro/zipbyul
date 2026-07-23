package com.jipbyul.api.announcement.application.api;

import java.time.LocalDate;
import java.util.List;

public record AnnouncementSummary(
        long id,
        String pblancNo,
        String title,
        String supplyType,
        String regionName,
        LocalDate applyStart,
        LocalDate applyEnd,
        LocalDate winnerAnnounceDate,
        String sourceName,
        String sourceUrl,
        String marginGrade,
        String marginHouseType,
        Long marginManwon,
        Boolean priceCap,
        String providerCode,
        String presentationType,
        String recruitmentType,
        List<String> targetGroups,
        List<String> regions,
        LocalDate publishedDate,
        String noticeStatus,
        long siteCount,
        Long totalSupplyCount,
        Long minDepositWon,
        Long minMonthlyRentWon) {

}
