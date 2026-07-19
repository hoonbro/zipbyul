package com.jipbyul.api.complex.application.api;

public record ComplexAnnouncementMatch(
        String complexNorm,
        String guName,
        ComplexSearchItem.ActiveAnnouncement announcement) {}
