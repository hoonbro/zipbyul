package com.jipbyul.api.watch.application.api;

import java.util.List;
import java.util.UUID;

public interface WatchQuery {
    List<String> watchRegions(UUID anonymousId);

    List<RegionSummaryItem> summary(List<String> guNames);
}
