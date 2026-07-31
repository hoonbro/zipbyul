package com.jipbyul.api.margin.application.api;

/** 단지 identity 검증 커맨드 발행 결과. collector가 drain해 승격과 실거래 연결을 적용한다. */
public record ComplexIdentityReviewResult(long commandId, String status) {}
