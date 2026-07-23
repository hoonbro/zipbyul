package com.jipbyul.api.announcement.application.api;

import com.jipbyul.api.margin.application.api.AnnouncementMargin;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record AnnouncementDetail(
        long id,
        String pblancNo,
        String title,
        String supplyType,
        String regionName,
        String bjdCode,
        LocalDate applyStart,
        LocalDate applyEnd,
        LocalDate winnerAnnounceDate,
        LocalDate contractDate,
        String sourceName,
        String sourceUrl,
        String marginGrade,
        String marginHouseType,
        Long marginManwon,
        Boolean priceCap,
        Map<String, Object> summary,
        OffsetDateTime collectedAt,
        OffsetDateTime updatedAt,
        AnnouncementMargin margin,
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
        Long minMonthlyRentWon,
        List<AnnouncementSchedule> schedules,
        List<AnnouncementSite> sites,
        List<AnnouncementAttachment> attachments,
        List<AnnouncementEligibility> eligibilities) {}
