package com.jipbyul.api.margin;

import com.jipbyul.api.margin.application.api.CrosswalkCandidate;
import com.jipbyul.api.margin.application.api.CrosswalkReviewResult;
import com.jipbyul.api.margin.application.service.CrosswalkReviewService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 UNVERIFIED project↔complex crosswalk를 수동 검증한다(DATA-03). */
@RestController
@RequestMapping("/internal/margin/crosswalk")
public class CrosswalkReviewController {

    private final CrosswalkReviewService service;

    public CrosswalkReviewController(CrosswalkReviewService service) {
        this.service = service;
    }

    @GetMapping("/candidates")
    public List<CrosswalkCandidate> candidates(@RequestParam(defaultValue = "50") int limit) {
        return service.candidates(limit);
    }

    @PostMapping("/review")
    public CrosswalkReviewResult review(@RequestBody ReviewRequest request) {
        return service.review(
                request.projectId(),
                request.complexId(),
                request.expectedRevisionId(),
                request.decision(),
                request.reason(),
                request.reviewer());
    }

    public record ReviewRequest(
            String projectId,
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {}
}
