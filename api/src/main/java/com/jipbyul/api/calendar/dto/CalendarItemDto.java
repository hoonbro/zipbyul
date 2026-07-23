package com.jipbyul.api.calendar.dto;

import java.time.LocalDate;

public record CalendarItemDto(
        long eventId,
        String refType,
        long refId,
        String eventType,
        String regionName,
        LocalDate eventDate,
        long dDay,
        String title,
        String supplyType,
        String sourceName,
        String sourceUrl,
        String marginGrade, // deprecated legacy 필드. Phase 0부터 항상 null
        Boolean priceCap, // housing_announcements.price_cap_yn 원천값
        Boolean unranked,
        Double currentRate) { // RATE_DECISION 카드 「현재 2.25%」 — 최신 BASE_RATE 스냅샷

    public CalendarItemDto withCurrentRate(Double rate) {
        return new CalendarItemDto(eventId, refType, refId, eventType, regionName, eventDate,
                dDay, title, supplyType, sourceName, sourceUrl, marginGrade, priceCap, unranked, rate);
    }
}
