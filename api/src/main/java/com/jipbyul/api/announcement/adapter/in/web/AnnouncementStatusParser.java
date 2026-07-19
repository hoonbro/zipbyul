package com.jipbyul.api.announcement.adapter.in.web;

import com.jipbyul.api.announcement.domain.AnnouncementStatus;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;

public final class AnnouncementStatusParser {

    private AnnouncementStatusParser() {}

    public static AnnouncementStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AnnouncementStatus.valueOf(raw.toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
                    ErrorCode.INVALID_ENUM, "지원하지 않는 status입니다: " + raw);
        }
    }
}
