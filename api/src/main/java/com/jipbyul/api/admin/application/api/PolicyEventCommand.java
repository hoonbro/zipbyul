package com.jipbyul.api.admin.application.api;

import java.time.LocalDate;

public record PolicyEventCommand(String title, LocalDate eventDate, String sourceUrl, boolean seoulWide) {}
