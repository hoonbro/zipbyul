package com.jipbyul.api.complex.application.api;

import java.util.List;

/** 단지 검색 응답. suggestions는 items 0건일 때 유사도 제안(E2). */
public record ComplexSearchResponse(
        List<ComplexSearchItem> items,
        List<ComplexSearchItem> suggestions) {}
