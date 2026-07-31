package com.jipbyul.api.margin.application.service;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.margin.application.api.ComplexIdentityCandidate;
import com.jipbyul.api.margin.application.api.ComplexIdentityReviewResult;
import com.jipbyul.api.margin.application.api.ReviewedComplex;
import com.jipbyul.api.margin.application.port.out.ComplexIdentityReviewStore;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** DATA-03 수동 단지 identity 검증. 검증 결정은 사람이 하고, 이 서비스는 그 결정을 커맨드로 발행한다. */
@Service
public class ComplexIdentityReviewService {

    /** UNVERIFIED는 §17-1.7의 정정 — 이미 내린 결정을 철회해 재검토 대기로 되돌린다. */
    private static final Set<String> DECISIONS = Set.of("VERIFIED", "REJECTED", "UNVERIFIED");

    private final ComplexIdentityReviewStore store;

    public ComplexIdentityReviewService(ComplexIdentityReviewStore store) {
        this.store = store;
    }

    public List<ComplexIdentityCandidate> candidates(int limit) {
        return store.candidates(Math.max(1, Math.min(limit, 200)));
    }

    /** 이미 결정된 단지 — 정정·재검증 대상을 찾기 위한 목록. */
    public List<ReviewedComplex> reviewed(int limit) {
        return store.reviewed(Math.max(1, Math.min(limit, 200)));
    }

    public ComplexIdentityReviewResult review(
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {
        String normalized = decision == null ? "" : decision.trim().toUpperCase();
        if (!DECISIONS.contains(normalized)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "decision은 VERIFIED 또는 REJECTED여야 합니다.");
        }
        if (complexId == null || complexId.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "complexId가 필요합니다.");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "검토 근거(reason)가 필요합니다.");
        }
        String actor = reviewer == null || reviewer.isBlank() ? "operator" : reviewer.trim();
        return store.issue(complexId.trim(), expectedRevisionId, normalized, reason.trim(), actor);
    }
}
