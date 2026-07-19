package com.jipbyul.api.feed.application.api;

import java.time.OffsetDateTime;

public record FeedFreshness(OffsetDateTime lastSuccess, boolean anyUnavailable) {}
