package com.jipbyul.api.announcement.application.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record AnnouncementQuery(
        List<String> regions,
        Scope scope,
        UUID anonymousId,
        List<String> supplyTypes,
        String providerCode,
        String presentationType,
        String recruitmentType,
        List<String> targetGroups,
        Long supplyCountMin,
        Long supplyCountMax,
        Status status,
        Integer deadlineWithin,
        LocalDate today) {

    public enum Scope {
        ALL,
        WATCH,
        SEOUL,
        GYEONGGI
    }

    public enum Status {
        OPEN,
        UPCOMING,
        CLOSED
    }
}
