package com.jipbyul.api.margin.application.service;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationCandidate;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationReviewResult;
import com.jipbyul.api.margin.application.port.out.AnnouncementClassificationReviewStore;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 사람이 확정한 source-neutral 공고 분류를 Collector command로 발행한다. */
@Service
public class AnnouncementClassificationReviewService {

    private static final Set<String> PROPERTY_INTERESTS =
            Set.of("COMPLETED_OWNERSHIP", "PRESALE_RIGHT", "OCCUPANCY_RIGHT", "UNKNOWN");
    private static final Set<String> RESUPPLY_REASONS =
            Set.of("INITIAL_SUPPLY", "REMAINDER", "CONTRACT_CANCELLATION",
                    "ILLEGAL_ACT_REISSUE", "OPTIONAL_SUPPLY", "UNKNOWN");
    private static final Set<String> OCCUPANCY_STATES =
            Set.of("PRE_OCCUPANCY", "POST_OCCUPANCY", "UNKNOWN");

    private final AnnouncementClassificationReviewStore store;

    public AnnouncementClassificationReviewService(AnnouncementClassificationReviewStore store) {
        this.store = store;
    }

    public List<AnnouncementClassificationCandidate> candidates(int limit) {
        return store.candidates(Math.max(1, Math.min(limit, 200)));
    }

    public AnnouncementClassificationReviewResult review(
            long announcementId,
            Long expectedRevisionId,
            String propertyInterest,
            String resupplyReason,
            String occupancyState,
            String reason,
            String reviewer) {
        if (announcementId <= 0) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "announcementId가 필요합니다.");
        }
        String normalizedInterest = normalize(propertyInterest);
        String normalizedReason = normalize(resupplyReason);
        String normalizedOccupancy = normalize(occupancyState);
        if (!PROPERTY_INTERESTS.contains(normalizedInterest)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 propertyInterest입니다.");
        }
        if (!RESUPPLY_REASONS.contains(normalizedReason)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 resupplyReason입니다.");
        }
        if (!OCCUPANCY_STATES.contains(normalizedOccupancy)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 occupancyState입니다.");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "검토 근거(reason)가 필요합니다.");
        }
        String actor = reviewer == null || reviewer.isBlank() ? "operator" : reviewer.trim();
        return store.issue(
                announcementId,
                expectedRevisionId,
                normalizedInterest,
                normalizedReason,
                normalizedOccupancy,
                reason.trim(),
                actor);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase();
    }
}
