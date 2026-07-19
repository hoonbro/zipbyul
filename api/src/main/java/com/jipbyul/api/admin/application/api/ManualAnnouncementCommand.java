package com.jipbyul.api.admin.application.api;

import java.util.List;

public record ManualAnnouncementCommand(
        String title,
        String supplyType,
        String guName,
        String dongName,
        String applyStart,
        String applyEnd,
        String winnerDate,
        String contractDate,
        String sourceUrl,
        List<Unit> units,
        List<String> regions,
        String recruitmentType,
        List<String> targetGroups,
        String publishedDate,
        String noticeStatus,
        List<Site> sites,
        List<Attachment> attachments) {

    public record Unit(String houseType, Double areaM2, Integer supplyCount, Long supplyAmountManwon) {}

    public record Site(
            String sourceSiteRef,
            String siteKind,
            String name,
            String address,
            String guName,
            String dongName,
            List<Offering> offerings) {}

    public record Offering(
            String targetGroup,
            String houseType,
            Double areaM2,
            Integer totalCount,
            Integer supplyCount,
            Integer waitlistCount,
            Long depositMinWon,
            Long depositMaxWon,
            Long monthlyRentMinWon,
            Long monthlyRentMaxWon,
            String termsText) {}

    public record Attachment(String fileType, String fileName, String fileUrl) {}
}
