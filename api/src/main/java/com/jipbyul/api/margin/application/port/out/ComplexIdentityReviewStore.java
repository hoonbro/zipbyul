package com.jipbyul.api.margin.application.port.out;

import com.jipbyul.api.margin.application.api.ComplexIdentityCandidate;
import com.jipbyul.api.margin.application.api.ComplexIdentityReviewResult;
import com.jipbyul.api.margin.application.api.ReviewedComplex;
import java.util.List;

/** DATA-03 수동 단지 identity 검증: 후보 조회, 결정 이력 조회, 검증 커맨드 발행. */
public interface ComplexIdentityReviewStore {

    List<ComplexIdentityCandidate> candidates(int limit);

    /** 이미 결정된 단지 목록 — §17-1.7 정정·재검증 대상. */
    List<ReviewedComplex> reviewed(int limit);

    /** COMPLEX_IDENTITY_REVIEW 커맨드를 PENDING으로 발행한다(collector가 적용). */
    ComplexIdentityReviewResult issue(
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer);
}
