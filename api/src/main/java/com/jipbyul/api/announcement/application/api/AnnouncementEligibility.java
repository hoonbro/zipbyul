package com.jipbyul.api.announcement.application.api;

import java.util.Map;

public record AnnouncementEligibility(
        long id,
        String targetGroup,
        String priorityRank,
        Map<String, Object> rules,
        String note) {}
