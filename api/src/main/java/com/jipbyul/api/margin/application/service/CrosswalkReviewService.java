package com.jipbyul.api.margin.application.service;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.margin.application.api.CrosswalkCandidate;
import com.jipbyul.api.margin.application.api.CrosswalkReviewResult;
import com.jipbyul.api.margin.application.port.out.CrosswalkReviewStore;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** DATA-03 수동 crosswalk 검증. 검증 결정은 사람이 하고, 이 서비스는 그 결정을 커맨드로 발행한다. */
@Service
public class CrosswalkReviewService {

    private static final Set<String> DECISIONS = Set.of("VERIFIED", "REJECTED");

    private final CrosswalkReviewStore store;

    public CrosswalkReviewService(CrosswalkReviewStore store) {
        this.store = store;
    }

    public List<CrosswalkCandidate> candidates(int limit) {
        return store.candidates(Math.max(1, Math.min(limit, 200)));
    }

    public CrosswalkReviewResult review(
            String projectId,
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {
        String normalized = decision == null ? "" : decision.trim().toUpperCase();
        if (!DECISIONS.contains(normalized)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "decision은 VERIFIED 또는 REJECTED여야 합니다.");
        }
        if (projectId == null || projectId.isBlank() || complexId == null || complexId.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "projectId·complexId가 필요합니다.");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "검토 근거(reason)가 필요합니다.");
        }
        String actor = reviewer == null || reviewer.isBlank() ? "operator" : reviewer.trim();
        return store.issue(
                projectId.trim(), complexId.trim(), expectedRevisionId, normalized, reason.trim(), actor);
    }
}
