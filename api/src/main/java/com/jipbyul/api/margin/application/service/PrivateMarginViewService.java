package com.jipbyul.api.margin.application.service;

import com.jipbyul.api.margin.application.api.PrivateMarginUnit;
import com.jipbyul.api.margin.application.api.PrivateMarginView;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginSnapshot;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 개인용 화면에 현재 SHADOW 결과를 투영한다.
 *
 * <p>기본값은 비활성이다. 활성화해도 SHADOW 판정을 CALIBRATED/PUBLIC으로 승격하지 않으며,
 * 공급금액과 비교가격 중앙값이 모두 있을 때만 단순 가격차이를 만든다.
 */
@Service
public class PrivateMarginViewService {

    private final ShadowMarginQueryService shadowService;
    private final boolean enabled;

    public PrivateMarginViewService(
            ShadowMarginQueryService shadowService,
            @Value("${safety-margin.private-view-enabled:false}") boolean enabled) {
        this.shadowService = shadowService;
        this.enabled = enabled;
    }

    public PrivateMarginView current(long announcementId) {
        if (!enabled) {
            return null;
        }
        return shadowService.currentDetail(announcementId)
                .map(detail -> new PrivateMarginView(
                        detail.publication().publicationId(),
                        detail.publication().calculationDate(),
                        detail.publication().calculatedAt(),
                        detail.publication().formulaVersion(),
                        detail.snapshots().stream()
                                .filter(snapshot -> "PRIMARY".equals(snapshot.evaluationRole()))
                                .map(PrivateMarginViewService::unit)
                                .toList()))
                .orElse(null);
    }

    private static PrivateMarginUnit unit(ShadowMarginSnapshot snapshot) {
        BigDecimal point = snapshot.pointEstimateManwon();
        BigDecimal supply = snapshot.supplyAmountManwon() == null
                ? null
                : BigDecimal.valueOf(snapshot.supplyAmountManwon());
        BigDecimal difference = point == null || supply == null ? null : point.subtract(supply);
        BigDecimal ratio = difference == null || point.signum() <= 0
                ? null
                : difference.divide(point, 8, RoundingMode.HALF_UP);
        return new PrivateMarginUnit(
                snapshot.snapshotId(),
                snapshot.houseType(),
                snapshot.areaM2(),
                snapshot.valuationBasis(),
                snapshot.supplyAmountManwon(),
                point,
                snapshot.evidenceP25Manwon(),
                snapshot.evidenceP75Manwon(),
                difference,
                ratio,
                snapshot.transactionCount(),
                snapshot.distinctComplexCount(),
                snapshot.unavailableReason(),
                snapshot.marketAsOfDate(),
                snapshot.evidenceCutoffDate());
    }
}
