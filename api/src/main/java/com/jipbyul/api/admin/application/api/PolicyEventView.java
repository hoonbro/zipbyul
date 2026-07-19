package com.jipbyul.api.admin.application.api;

import java.time.LocalDate;

public record PolicyEventView(long id, String eventType, String title, LocalDate eventDate,
                              boolean seoulWide, String sourceUrl) {}
