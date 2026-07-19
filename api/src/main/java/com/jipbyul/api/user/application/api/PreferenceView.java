package com.jipbyul.api.user.application.api;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record PreferenceView(
        UUID anonymousId,
        String alertLevel,
        List<String> interestTypes,
        boolean txAlertOptin,
        boolean dailyDigestEnabled,
        LocalTime dailyDigestTime,
        LocalTime dndStart,
        LocalTime dndEnd,
        List<WatchRegionView> watchRegions,
        OffsetDateTime updatedAt) {
    public record WatchRegionView(String guName, String sidoName) {}
}
