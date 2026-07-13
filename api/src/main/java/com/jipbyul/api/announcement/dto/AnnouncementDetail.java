package com.jipbyul.api.announcement.dto;

import com.jipbyul.api.margin.dto.AnnouncementMargin;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.List;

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
