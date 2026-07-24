package com.jipbyul.api.margin.application.api;

/** crosswalk 검증 커맨드 발행 결과. collector가 drain해 실제 승격을 적용한다. */
public record CrosswalkReviewResult(long commandId, String status) {}
