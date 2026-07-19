package com.jipbyul.api.announcement.application.api;

public record AnnouncementOffering(
        long id,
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
