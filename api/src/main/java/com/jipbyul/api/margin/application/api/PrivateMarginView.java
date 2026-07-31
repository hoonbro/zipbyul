package com.jipbyul.api.margin.application.api;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 개인용으로만 노출하는 미승인 SHADOW 계산 결과. */
public record PrivateMarginView(
        long publicationId,
        LocalDate calculationDate,
        OffsetDateTime calculatedAt,
        String formulaVersion,
        List<PrivateMarginUnit> units) {}
