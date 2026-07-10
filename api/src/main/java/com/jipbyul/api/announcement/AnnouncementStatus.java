package com.jipbyul.api.announcement;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;

/** 접수 상태 필터 (F1 접수중/접수 예정/마감). */
public enum AnnouncementStatus {
    OPEN, UPCOMING, CLOSED;

    public static AnnouncementStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 status입니다: " + raw);
        }
    }
}
