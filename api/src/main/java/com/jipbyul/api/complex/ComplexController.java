package com.jipbyul.api.complex;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.complex.application.api.ComplexDetail;
import com.jipbyul.api.complex.application.api.ComplexSearchResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/complexes")
public class ComplexController {

    private final ComplexService service;

    public ComplexController(ComplexService service) {
        this.service = service;
    }

    @GetMapping
    public ComplexSearchResponse search(
            @RequestParam(required = false) String gu,
            @RequestParam String q) {
        if (q == null || q.trim().length() < 2) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "단지 검색어는 두 글자 이상 입력해 주세요.");
        }
        return service.search(gu == null || gu.isBlank() ? null : gu, q);
    }

    @GetMapping("/detail")
    public ComplexDetail detail(
            @RequestParam String gu,
            @RequestParam String norm) {
        if (gu == null || gu.isBlank() || norm == null || norm.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REGION, "자치구(gu)와 단지(norm)가 필요합니다.");
        }
        return service.detail(gu, norm);
    }
}
