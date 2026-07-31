package com.jipbyul.api.margin.application.api;

import java.time.LocalDate;

/** 운영자가 source-neutral 공고 분류를 검토할 때 필요한 현재 근거. */
public record AnnouncementClassificationCandidate(
        long announcementId,
        String projectId,
        String title,
        String sourceCode,
        String guName,
        Long classificationRevisionId,
        String propertyInterest,
        String resupplyReason,
        String occupancyState,
        String projectAddress,
        String plannedMoveInYm,
        String complexAddress,
        LocalDate approvalDate,
        Integer householdCount,
        boolean hasCoordinates,
        int activeUnitCount,
        String pendingCommandStatus) {}
