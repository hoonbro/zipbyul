package com.jipbyul.api.margin;

import com.jipbyul.api.margin.application.api.ComplexIdentityCandidate;
import com.jipbyul.api.margin.application.api.ComplexIdentityReviewResult;
import com.jipbyul.api.margin.application.api.ReviewedComplex;
import com.jipbyul.api.margin.application.service.ComplexIdentityReviewService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 UNVERIFIED canonical 단지를 수동 검증한다(DATA-03). 승인 시 실거래가 연결된다. */
@RestController
@RequestMapping("/internal/margin/complex-identity")
public class ComplexIdentityReviewController {

    private final ComplexIdentityReviewService service;

    public ComplexIdentityReviewController(ComplexIdentityReviewService service) {
        this.service = service;
    }

    @GetMapping("/candidates")
    public List<ComplexIdentityCandidate> candidates(@RequestParam(defaultValue = "50") int limit) {
        return service.candidates(limit);
    }

    /** 정정·재검증 대상 — 이미 결정된 단지와 연결된 실거래 수. */
    @GetMapping("/reviewed")
    public List<ReviewedComplex> reviewed(@RequestParam(defaultValue = "50") int limit) {
        return service.reviewed(limit);
    }

    @PostMapping("/review")
    public ComplexIdentityReviewResult review(@RequestBody ReviewRequest request) {
        return service.review(
                request.complexId(),
                request.expectedRevisionId(),
                request.decision(),
                request.reason(),
                request.reviewer());
    }

    public record ReviewRequest(
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {}
}
