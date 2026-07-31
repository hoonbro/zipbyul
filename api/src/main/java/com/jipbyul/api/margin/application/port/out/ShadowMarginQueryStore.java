package com.jipbyul.api.margin.application.port.out;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShadowMarginQueryStore {

    List<ShadowMarginPublication> publications(int limit);

    Optional<ShadowMarginPublication> publication(long publicationId);

    Optional<ShadowMarginPublication> currentPublication(long announcementId);

    List<ShadowMarginSnapshot> snapshots(long publicationId);

    boolean shadowSnapshotExists(long snapshotId);

    List<ShadowMarginComparable> comparables(long snapshotId, Boolean included, int limit);

    record ShadowMarginPublication(
            long publicationId,
            long announcementId,
            String announcementTitle,
            String publicationScope,
            OffsetDateTime publishedAt,
            LocalDate calculationDate,
            OffsetDateTime calculatedAt,
            String formulaVersion,
            String configVersion,
            String status,
            int expectedPrimaryUnitCount,
            int completedPrimaryUnitCount,
            int snapshotCount,
            int unavailableCount) {}

    record ShadowMarginSnapshot(
            long snapshotId,
            long announcementUnitId,
            String houseType,
            BigDecimal areaM2,
            String evaluationRole,
            String valuationBasis,
            String candidatePolicyId,
            String evidenceBasis,
            String capturedModelStatus,
            String priceVerdict,
            String unavailableReason,
            BigDecimal pointEstimateManwon,
            BigDecimal evidenceP25Manwon,
            BigDecimal evidenceP75Manwon,
            Long supplyAmountManwon,
            int transactionCount,
            int distinctComplexCount,
            LocalDate marketAsOfDate,
            LocalDate evidenceCutoffDate,
            LocalDate comparableEndDate,
            String indexCode,
            String indexReferenceMonth) {}

    record ShadowMarginComparable(
            long comparableId,
            long transactionRevisionId,
            boolean included,
            String reason,
            BigDecimal modelInputPrice,
            BigDecimal timeAdjustedPrice,
            BigDecimal candidateValue,
            UUID complexId,
            String propertyInterest,
            BigDecimal distanceM,
            Integer rank,
            LocalDate contractDate,
            BigDecimal areaM2,
            Long rawPriceManwon,
            String dealingType) {}
}
