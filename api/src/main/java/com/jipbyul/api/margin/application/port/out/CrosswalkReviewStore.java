package com.jipbyul.api.margin.application.port.out;

import com.jipbyul.api.margin.application.api.CrosswalkCandidate;
import com.jipbyul.api.margin.application.api.CrosswalkReviewResult;
import java.util.List;

/** DATA-03 수동 crosswalk 검증: 후보 조회와 검증 커맨드 발행. */
public interface CrosswalkReviewStore {

    List<CrosswalkCandidate> candidates(int limit);

    /** PROJECT_COMPLEX_CROSSWALK_REVIEW 커맨드를 PENDING으로 발행한다(collector가 적용). */
    CrosswalkReviewResult issue(
            String projectId,
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer);
}
