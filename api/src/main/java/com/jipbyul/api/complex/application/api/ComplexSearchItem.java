package com.jipbyul.api.complex.application.api;

import java.time.LocalDate;

public record ComplexSearchItem(
        String complexNorm,
        String displayName,
        String guName,
        String dongName,
        Integer buildYear,
        long transactionCount,
        LocalDate lastContractDate,
        Long latestSalePriceManwon,
        ActiveAnnouncement activeAnnouncement) {

    /** 이 단지의 진행중 공고 (C1 "공고 D-1 · 무순위 접수중" 뱃지). */
    public record ActiveAnnouncement(
            long id,
            String title,
            String supplyType,
            LocalDate applyStart,
            LocalDate applyEnd) {}

    public ComplexSearchItem withAnnouncement(ActiveAnnouncement ann) {
        return new ComplexSearchItem(complexNorm, displayName, guName, dongName, buildYear,
                transactionCount, lastContractDate, latestSalePriceManwon, ann);
    }
}
