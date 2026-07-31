package com.jipbyul.api.margin;

import com.jipbyul.api.margin.application.api.AnnouncementClassificationCandidate;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationReviewResult;
import com.jipbyul.api.margin.application.service.AnnouncementClassificationReviewService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 공고의 평가 분류를 근거와 함께 확정한다. */
@RestController
@RequestMapping("/internal/margin/classifications")
public class AnnouncementClassificationReviewController {

    private final AnnouncementClassificationReviewService service;

    public AnnouncementClassificationReviewController(
            AnnouncementClassificationReviewService service) {
        this.service = service;
    }

    @GetMapping("/candidates")
    public List<AnnouncementClassificationCandidate> candidates(
            @RequestParam(defaultValue = "50") int limit) {
        return service.candidates(limit);
    }

    @PostMapping("/review")
    public AnnouncementClassificationReviewResult review(@RequestBody ReviewRequest request) {
        return service.review(
                request.announcementId(),
                request.expectedRevisionId(),
                request.propertyInterest(),
                request.resupplyReason(),
                request.occupancyState(),
                request.reason(),
                request.reviewer());
    }

    public record ReviewRequest(
            long announcementId,
            Long expectedRevisionId,
            String propertyInterest,
            String resupplyReason,
            String occupancyState,
            String reason,
            String reviewer) {}
}
