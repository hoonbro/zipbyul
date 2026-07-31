package com.jipbyul.api.margin.application.service;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginComparable;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginPublication;
import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore.ShadowMarginSnapshot;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class ShadowMarginQueryService {

    private final ShadowMarginQueryStore store;

    public ShadowMarginQueryService(ShadowMarginQueryStore store) {
        this.store = store;
    }

    public List<ShadowMarginPublication> publications(int limit) {
        return store.publications(clamp(limit, 1, 200));
    }

    public ShadowMarginDetail detail(long publicationId) {
        ShadowMarginPublication publication = store.publication(publicationId)
                .orElseThrow(ShadowMarginQueryService::notFound);
        return new ShadowMarginDetail(publication, store.snapshots(publicationId));
    }

    public Optional<ShadowMarginDetail> currentDetail(long announcementId) {
        return store.currentPublication(announcementId)
                .map(publication -> new ShadowMarginDetail(
                        publication, store.snapshots(publication.publicationId())));
    }

    public List<ShadowMarginComparable> comparables(long snapshotId, Boolean included, int limit) {
        if (!store.shadowSnapshotExists(snapshotId)) {
            throw notFound();
        }
        return store.comparables(snapshotId, included, clamp(limit, 1, 1000));
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.min(Math.max(value, minimum), maximum);
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND, "SHADOW 평가 결과를 찾을 수 없습니다.");
    }

    public record ShadowMarginDetail(
            ShadowMarginPublication publication, List<ShadowMarginSnapshot> snapshots) {}
}
