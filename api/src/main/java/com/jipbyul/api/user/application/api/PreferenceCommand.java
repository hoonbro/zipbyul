package com.jipbyul.api.user.application.api;

import com.jipbyul.api.user.domain.AlertLevel;
import com.jipbyul.api.user.domain.InterestType;
import java.time.LocalTime;
import java.util.List;

public record PreferenceCommand(
        AlertLevel alertLevel,
        List<InterestType> interestTypes,
        boolean txAlertOptin,
        boolean dailyDigestEnabled,
        LocalTime dailyDigestTime,
        LocalTime dndStart,
        LocalTime dndEnd,
        List<String> watchRegions) {}
