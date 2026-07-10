package com.jipbyul.api.source.dto;

import java.time.OffsetDateTime;

public record SourceStatusItem(
        String sourceCode,
        String name,
        String grade,
        OffsetDateTime lastSuccessAt,
        boolean displayAvailable) {}
