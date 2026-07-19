package com.jipbyul.api.common.web;

/** 공통 HTTP 에러 envelope. */
public record ErrorResponse(Error error) {

    public record Error(String code, String message, String traceId) {}

    public static ErrorResponse of(String code, String message, String traceId) {
        return new ErrorResponse(new Error(code, message, traceId));
    }
}
