package com.jipbyul.api.announcement.dto;

import java.time.LocalDate;

public record AnnouncementSummary(
        long id,
        String pblancNo,
        String title,
        String supplyType,
        String regionName,
        LocalDate applyStart,
        LocalDate applyEnd,
        LocalDate winnerAnnounceDate,
        String sourceName,
        String sourceUrl,
        String marginGrade,
        String marginHouseType,
        Long marginManwon,
        Boolean priceCap) {

    /** 마진 일괄계산 결과 부착 (M3 카드 「59A +1.7억」·W2 분양가상한). */
    public AnnouncementSummary withMargin(String grade, String houseType, Long manwon, Boolean cap) {
        return new AnnouncementSummary(id, pblancNo, title, supplyType, regionName,
                applyStart, applyEnd, winnerAnnounceDate, sourceName, sourceUrl,
                grade, houseType, manwon, cap);
    }
}
