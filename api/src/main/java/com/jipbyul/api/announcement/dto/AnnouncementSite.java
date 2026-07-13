package com.jipbyul.api.announcement.dto;

import java.util.List;

public record AnnouncementSite(
        long id,
        String siteKind,
        String name,
        String address,
        String regionName,
        String dongName,
        List<AnnouncementOffering> offerings) {}
