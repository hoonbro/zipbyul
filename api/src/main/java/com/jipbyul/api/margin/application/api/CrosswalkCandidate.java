package com.jipbyul.api.margin.application.api;

import java.time.LocalDate;

/**
 * 수동 검증 대기 중인 project↔canonical complex 후보 (UNVERIFIED crosswalk).
 * 검토자가 같은 실체인지 판단할 근거(주소·좌표·거리·사용승인일·세대수)를 함께 싣는다.
 */
public record CrosswalkCandidate(
        long revisionId,
        String projectId,
        String complexId,
        String projectLabel,
        String projectAddress,
        Double projectLat,
        Double projectLng,
        String plannedMoveInYm,
        String complexAddress,
        Double complexLat,
        Double complexLng,
        LocalDate approvalDate,
        Integer householdCount,
        Integer distanceMeters) {}
