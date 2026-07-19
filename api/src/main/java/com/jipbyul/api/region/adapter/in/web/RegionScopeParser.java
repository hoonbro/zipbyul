package com.jipbyul.api.region.adapter.in.web;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.region.domain.RegionScope;

public final class RegionScopeParser {

    private RegionScopeParser() {}

    public static RegionScope parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return RegionScope.valueOf(raw);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
                    ErrorCode.INVALID_ENUM, "지원하지 않는 지역범위입니다: " + raw);
        }
    }
}
