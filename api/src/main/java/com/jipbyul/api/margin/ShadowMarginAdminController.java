package com.jipbyul.api.margin;

import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginComparable;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginPublication;
import com.jipbyul.api.margin.application.service.ShadowMarginQueryService;
import com.jipbyul.api.margin.application.service.ShadowMarginQueryService.ShadowMarginDetail;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Phase 2 SHADOW 전용 근거 조회. 공개 API에서 사용하지 않는다. */
@RestController
@RequestMapping("/internal/margin/shadow")
public class ShadowMarginAdminController {

    private final ShadowMarginQueryService service;

    public ShadowMarginAdminController(ShadowMarginQueryService service) {
        this.service = service;
    }

    @GetMapping
    public List<ShadowMarginPublication> publications(@RequestParam(defaultValue = "50") int limit) {
        return service.publications(limit);
    }

    @GetMapping("/{publicationId}")
    public ShadowMarginDetail detail(@PathVariable long publicationId) {
        return service.detail(publicationId);
    }

    @GetMapping("/snapshots/{snapshotId}/comparables")
    public List<ShadowMarginComparable> comparables(
            @PathVariable long snapshotId,
            @RequestParam(required = false) Boolean included,
            @RequestParam(defaultValue = "200") int limit) {
        return service.comparables(snapshotId, included, limit);
    }
}
