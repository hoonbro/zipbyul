package com.jipbyul.api.source.application.api;

import java.time.OffsetDateTime;

public record SourceStatusView(String sourceCode, String name, String grade,
                               OffsetDateTime lastSuccessAt, boolean displayAvailable) {}
