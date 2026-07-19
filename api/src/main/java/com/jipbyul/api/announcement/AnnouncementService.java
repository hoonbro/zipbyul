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
import com.jipbyul.api.margin.application.api.AnnouncementMargin;
import com.jipbyul.api.margin.application.api.SafetyMarginQuery;
import com.jipbyul.api.margin.application.api.UnitMargin;
import com.jipbyul.api.region.domain.RegionScope;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class AnnouncementService {

    /** 마진 등급 필터는 후보 등급을 일괄 계산하므로 조회량을 제한한다. */
    private static final int MARGIN_FILTER_CAP = 500;

    private final AnnouncementQueryStore queryStore;
    private final SafetyMarginQuery marginService;

    public AnnouncementService(
            AnnouncementQueryStore queryStore, SafetyMarginQuery marginService) {
        this.queryStore = queryStore;
        this.marginService = marginService;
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

        AnnouncementQuery query = query(filter, regions, scope, anonymousId);
        if (filter.hasMarginGrades()) {
            List<AnnouncementSummary> candidates =
                    queryStore.find(query, MARGIN_FILTER_CAP, 0L);
            Set<String> grades = filter.marginGrades().stream()
                    .map(grade -> grade.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            List<AnnouncementSummary> filtered = attachMargins(candidates).stream()
                    .filter(item -> item.marginGrade() != null
                            && grades.contains(item.marginGrade()))
                    .toList();
            List<AnnouncementSummary> pageItems = filtered.stream()
                    .skip((long) page * size)
                    .limit(size)
                    .toList();
            return new AnnouncementListResponse(pageItems, page, size, filtered.size());
        }

        long total = queryStore.count(query);
        List<AnnouncementSummary> items =
                queryStore.find(query, size, (long) page * size);
        return new AnnouncementListResponse(attachMargins(items), page, size, total);
    }

    public AnnouncementDetail detail(long id) {
        AnnouncementDetail detail = queryStore.detail(id)
                .orElseThrow(() -> new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND));
        AnnouncementMargin margin = marginService.compute(List.of(id)).get(id);
        return detail.withMargin(margin);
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
                filter.presentationType(),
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

    private List<AnnouncementSummary> attachMargins(List<AnnouncementSummary> items) {
        Map<Long, AnnouncementMargin> margins =
                marginService.compute(items.stream().map(AnnouncementSummary::id).toList());
        return items.stream().map(item -> {
            AnnouncementMargin margin = margins.get(item.id());
            if (margin == null) {
                return item;
            }
            UnitMargin best = margin.units().stream()
                    .filter(unit -> unit.marginManwon() != null)
                    .max(Comparator.comparingLong(UnitMargin::marginManwon))
                    .orElse(null);
            return item.withMargin(
                    margin.representativeGrade(),
                    best != null ? best.houseType() : null,
                    best != null ? best.marginManwon() : null,
                    margin.priceCap());
        }).toList();
    }

    private void requireRegion(String guName) {
        if (!queryStore.regionExists(guName)) {
            throw new ApiException(
                    ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
        }
    }
}
