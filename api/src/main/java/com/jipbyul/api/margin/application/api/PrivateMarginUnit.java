package com.jipbyul.api.margin.application.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 개인용 SHADOW 안전마진 한 줄.
 *
 * <p>simplePriceDifference는 선택 옵션·취득·금융·세금 비용을 반영한 정식 안전마진이 아니라
 * 비교가격 중앙값에서 공고의 공급금액을 단순 차감한 참고값이다.
 */
public record PrivateMarginUnit(
        long snapshotId,
        String houseType,
        BigDecimal areaM2,
        String valuationBasis,
        Long supplyAmountManwon,
        BigDecimal pointEstimateManwon,
        BigDecimal evidenceP25Manwon,
        BigDecimal evidenceP75Manwon,
        BigDecimal simplePriceDifferenceManwon,
        BigDecimal simplePriceDifferenceRatio,
        int transactionCount,
        int distinctComplexCount,
        String unavailableReason,
        LocalDate marketAsOfDate,
        LocalDate evidenceCutoffDate) {}
