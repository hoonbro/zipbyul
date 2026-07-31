package com.jipbyul.api.margin.application.port.out;

import com.jipbyul.api.margin.application.api.AnnouncementClassificationCandidate;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationReviewResult;
import java.util.List;

/** 공고 분류 후보 조회와 ANNOUNCEMENT_CLASSIFICATION_REVIEW command 발행. */
public interface AnnouncementClassificationReviewStore {

    List<AnnouncementClassificationCandidate> candidates(int limit);

    AnnouncementClassificationReviewResult issue(
            long announcementId,
            Long expectedRevisionId,
            String propertyInterest,
            String resupplyReason,
            String occupancyState,
            String reason,
            String reviewer);
}
