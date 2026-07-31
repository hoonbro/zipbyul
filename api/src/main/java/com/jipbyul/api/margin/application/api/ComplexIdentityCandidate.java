package com.jipbyul.api.margin.application.api;

import java.time.LocalDate;

/**
 * 수동 검증 대기 중인 canonical 단지 후보 (UNVERIFIED head revision).
 *
 * <p>검토자가 "공식 단지 = 실거래에 찍히는 그 단지"인지 판단할 근거를 함께 싣는다. 승인하면 collector가
 * {@code margin_complex_match_key}가 유일하다고 보장한 키로만 실거래를 연결하므로, 어떤 키로
 * 얼마나 붙을지를 {@code matchKey}·{@code matchValue}·{@code linkableTransactionCount}로 보여준다.
 */
public record ComplexIdentityCandidate(
        long revisionId,
        String complexId,
        String displayName,
        String address,
        String guName,
        LocalDate approvalDate,
        Integer householdCount,
        boolean hasCoordinates,
        String geocodeStatus,
        String matchKey,
        String matchValue,
        Long linkableTransactionCount,
        LocalDate lastContractDate,
        String pendingCommandStatus) {}
