package com.jipbyul.api.region;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;

/** 지역범위 프리셋(F3/F4·RG5/RG6). WATCH는 X-Anonymous-Id 필요. */
public enum RegionScope {
    ALL, SEOUL, GYEONGGI, WATCH;

    public static RegionScope parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 지역범위입니다: " + raw);
        }
    }

    /**
     * gu_name 컬럼(별칭 포함)에 대한 SQL 조건. 파라미터 바인딩은 호출부 책임:
     * SEOUL/GYEONGGI → :scopeSido, WATCH → :scopeAnonId.
     * gu_name IS NULL(전국 정책 이벤트·LH 시도 단위 공고 등 지역 미상)은 어떤 범위에서도
     * 제외하지 않는다 — 마감 공고 누락이 과노출보다 나쁘다.
     */
    public String condition(String guNameColumn) {
        return switch (this) {
            case ALL -> "";
            case SEOUL, GYEONGGI -> " AND (" + guNameColumn + " IS NULL OR " + guNameColumn
                    + " IN (SELECT gu_name FROM region_code WHERE sido_code = :scopeSido AND dong_name IS NULL))";
            case WATCH -> " AND (" + guNameColumn + " IS NULL OR " + guNameColumn
                    + " IN (SELECT gu_name FROM user_watch_regions WHERE anonymous_id = :scopeAnonId))";
        };
    }

    public String sidoCode() {
        return switch (this) {
            case SEOUL -> "11";
            case GYEONGGI -> "41";
            default -> null;
        };
    }
}
