package com.jipbyul.api.announcement;

import com.jipbyul.api.announcement.application.api.AnnouncementQuery;
import com.jipbyul.api.announcement.application.api.AnnouncementDetail;
import com.jipbyul.api.announcement.application.api.AnnouncementListResponse;
import com.jipbyul.api.announcement.application.api.AnnouncementSummary;
import com.jipbyul.api.announcement.application.port.out.AnnouncementQueryStore;
import com.jipbyul.api.announcement.domain.AnnouncementStatus;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.region.domain.RegionScope;
import com.jipbyul.api.margin.application.service.PrivateMarginViewService;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class AnnouncementService {

    private final AnnouncementQueryStore queryStore;
    private final PrivateMarginViewService privateMarginViewService;

    public AnnouncementService(
            AnnouncementQueryStore queryStore,
            PrivateMarginViewService privateMarginViewService) {
        this.queryStore = queryStore;
        this.privateMarginViewService = privateMarginViewService;
    }

    public AnnouncementListResponse list(
            AnnouncementFilter filter, UUID anonymousId, int page, int size) {
        validateSupplyCountRange(filter.supplyCountMin(), filter.supplyCountMax());
        List<String> regions = filter.effectiveRegions();
        RegionScope scope = filter.scope();
        if (!regions.isEmpty()) {
            regions.forEach(this::requireRegion);
            scope = null;
        }
        if (scope == RegionScope.WATCH && anonymousId == null) {
            throw new ApiException(
                    ErrorCode.UNAUTHORIZED, "scope=WATCH에는 X-Anonymous-Id가 필요합니다.");
        }

        if (filter.hasMarginGrades()) {
            Set<String> grades = filter.marginGrades().stream()
                    .map(grade -> grade.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            if (!grades.contains("UNAVAILABLE")
                    || (hasText(filter.presentationType())
                            && !"SALE".equalsIgnoreCase(filter.presentationType()))) {
                return new AnnouncementListResponse(List.of(), page, size, 0);
            }
        }

        AnnouncementQuery query = query(filter, regions, scope, anonymousId);
        long total = queryStore.count(query);
        List<AnnouncementSummary> items =
                queryStore.find(query, size, (long) page * size);
        return new AnnouncementListResponse(items, page, size, total);
    }

    public AnnouncementDetail detail(long id) {
        AnnouncementDetail detail = queryStore.detail(id)
                .orElseThrow(() -> new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND));
        return detail.withPrivateMargin(privateMarginViewService.current(id));
    }

    private AnnouncementQuery query(
            AnnouncementFilter filter,
            List<String> regions,
            RegionScope scope,
            UUID anonymousId) {
        return new AnnouncementQuery(
                regions,
                scope == null ? null : AnnouncementQuery.Scope.valueOf(scope.name()),
                anonymousId,
                filter.effectiveSupplyTypes(),
                filter.providerCode(),
                filter.hasMarginGrades() ? "SALE" : filter.presentationType(),
                filter.recruitmentType(),
                filter.targetGroups(),
                filter.supplyCountMin(),
                filter.supplyCountMax(),
                filter.status() == null
                        ? null
                        : AnnouncementQuery.Status.valueOf(filter.status().name()),
                filter.deadlineWithin(),
                Times.today());
    }

    private static void validateSupplyCountRange(Long min, Long max) {
        if ((min != null && min < 0)
                || (max != null && max < 0)
                || (min != null && max != null && min > max)) {
            throw new ApiException(
                    ErrorCode.INVALID_ENUM, "세대수 범위를 확인해 주세요.");
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void requireRegion(String guName) {
        if (!queryStore.regionExists(guName)) {
            throw new ApiException(
                    ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
        }
    }
}
