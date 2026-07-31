package com.jipbyul.api.margin.application.api;

import java.time.LocalDate;

/**
 * 이미 결정된 canonical 단지. §17-1.7의 정정·재검증 대상을 고르기 위한 목록이다.
 *
 * <p>{@code linkedTransactionCount}는 이 단지에 실제로 연결돼 있는 실거래 수다. 승인을 철회하면
 * 그만큼의 연결이 해제되므로 정정 영향 범위를 미리 보여준다.
 */
public record ReviewedComplex(
        long revisionId,
        String complexId,
        String displayName,
        String address,
        String guName,
        LocalDate approvalDate,
        Integer householdCount,
        String identityStatus,
        String reviewSource,
        Long linkedTransactionCount,
        String pendingCommandStatus) {}
