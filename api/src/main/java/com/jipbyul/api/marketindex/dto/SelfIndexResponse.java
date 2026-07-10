package com.jipbyul.api.marketindex.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** 집별 자체 산출 지수(시장온도·전세온도) 서빙 응답 — 주간 시계열. */
public record SelfIndexResponse(
        String indexCode,
        String name,
        String region,
        String regionName,
        Current current,
        List<Point> history,
        OffsetDateTime lastComputedAt,
        String disclaimer) {

    public record Current(String periodStart, BigDecimal value, String band, BigDecimal changeFromPrevWeek) {}

    public record Point(String periodStart, BigDecimal value) {}
}
