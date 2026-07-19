package com.jipbyul.api.margin.application.api;

import java.util.List;
import java.util.Map;

public interface SafetyMarginQuery {
    Map<Long, AnnouncementMargin> compute(List<Long> announcementIds);
}
