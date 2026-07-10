package com.jipbyul.api.user.dto;

public record DataPreview(
        String anonymousIdMasked,
        int deviceCount,
        int watchRegionCount,
        int watchComplexCount,
        int interestTypeCount,
        int notificationCount) {}
