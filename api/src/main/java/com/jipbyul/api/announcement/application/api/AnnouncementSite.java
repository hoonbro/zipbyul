package com.jipbyul.api.announcement.application.api;

import java.util.List;

public record AnnouncementSite(
        long id,
        String siteKind,
        String name,
        String address,
        String regionName,
        String dongName,
        String complexNorm,
        List<AnnouncementOffering> offerings) {}
