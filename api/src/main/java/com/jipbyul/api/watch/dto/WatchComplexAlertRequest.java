package com.jipbyul.api.watch.dto;

import jakarta.validation.constraints.NotNull;

public record WatchComplexAlertRequest(
        @NotNull Boolean txAlertEnabled) {}
