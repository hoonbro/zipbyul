package com.jipbyul.api.announcement;

import com.jipbyul.api.announcement.domain.AnnouncementStatus;
import com.jipbyul.api.region.domain.RegionScope;
import java.util.List;

/**
 * 공고 목록 필터(F1/F4). 모든 항목 nullable이며 null이면 미적용.
 * 지역 우선순위: regions(다중) > region(단일) > scope.
 */
public record AnnouncementFilter(
        String region,
        List<String> regions,
        RegionScope scope,
        String supplyType,
        List<String> supplyTypes,
        String providerCode,
        String presentationType,
        String recruitmentType,
        List<String> targetGroups,
        List<String> marginGrades,
        Long supplyCountMin,
        Long supplyCountMax,
        AnnouncementStatus status,
        Integer deadlineWithin) {

    public List<String> effectiveRegions() {
        if (regions != null && !regions.isEmpty()) {
            return regions;
        }
        return region != null && !region.isBlank() ? List.of(region) : List.of();
    }

    public List<String> effectiveSupplyTypes() {
        if (supplyTypes != null && !supplyTypes.isEmpty()) {
            return supplyTypes;
        }
        return supplyType != null && !supplyType.isBlank() ? List.of(supplyType) : List.of();
    }

    public boolean hasMarginGrades() {
        return marginGrades != null && !marginGrades.isEmpty();
    }
}
