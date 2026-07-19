package com.jipbyul.api.transaction;

import com.jipbyul.api.region.domain.RegionScope;
import java.time.LocalDate;
import java.util.List;

/**
 * 실거래 조회 필터. 모든 항목 nullable이며 null이면 해당 조건을 적용하지 않는다.
 * 지역 우선순위: bjdCodes(다중) > bjdCode(단일) > region/dong > scope.
 */
public record TransactionFilter(
        String region,
        String dong,
        String bjdCode,
        List<String> bjdCodes,
        RegionScope scope,
        String tradeType,
        List<String> propertyTypes,
        Long householdCountMin,
        Long householdCountMax,
        Double areaMin,
        Double areaMax,
        Long priceMin,
        Long priceMax,
        Integer floorMin,
        Integer floorMax,
        Integer buildYearMin,
        Integer buildYearMax,
        LocalDate contractFrom,
        LocalDate contractTo,
        Integer recentDays,
        Long rentMin,
        Long rentMax,
        Boolean sortConverted) {

    public static TransactionFilter empty() {
        return new TransactionFilter(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }
}
