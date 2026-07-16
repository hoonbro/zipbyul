package com.jipbyul.api.user.dto;

import jakarta.validation.constraints.NotBlank;

/** 베타 관심지역은 자치구 단위다. sidoName은 응답 표시용이며 요청에서는 무시한다. */
public record WatchRegionDto(@NotBlank String guName, String sidoName) {}
