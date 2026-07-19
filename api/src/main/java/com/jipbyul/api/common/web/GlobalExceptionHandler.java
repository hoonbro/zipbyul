package com.jipbyul.api.common.web;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException exception) {
        return build(exception.errorCode(), exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(
            MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .orElse(ErrorCode.INVALID_ENUM.defaultMessage());
        return build(ErrorCode.INVALID_ENUM, message);
    }

    @ExceptionHandler({
        MissingRequestHeaderException.class,
        MethodArgumentTypeMismatchException.class,
        HttpMessageNotReadableException.class
    })
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception exception) {
        return build(ErrorCode.INVALID_ENUM, ErrorCode.INVALID_ENUM.defaultMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception exception) {
        String traceId = newTraceId();
        log.error("unhandled error [traceId={}]", traceId, exception);
        return ResponseEntity.status(statusOf(ErrorCode.INTERNAL_ERROR))
                .body(ErrorResponse.of(
                        ErrorCode.INTERNAL_ERROR.name(),
                        ErrorCode.INTERNAL_ERROR.defaultMessage(),
                        traceId));
    }

    private ResponseEntity<ErrorResponse> build(ErrorCode code, String message) {
        String traceId = newTraceId();
        return ResponseEntity.status(statusOf(code))
                .body(ErrorResponse.of(code.name(), message, traceId));
    }

    private HttpStatus statusOf(ErrorCode code) {
        return switch (code) {
            case INVALID_REGION, INVALID_DATE_RANGE, INVALID_ENUM -> HttpStatus.BAD_REQUEST;
            case UNAUTHORIZED -> HttpStatus.FORBIDDEN;
            case ANONYMOUS_USER_NOT_FOUND, DEVICE_NOT_FOUND, ANNOUNCEMENT_NOT_FOUND ->
                    HttpStatus.NOT_FOUND;
            case ALREADY_EXISTS -> HttpStatus.CONFLICT;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case UPSTREAM_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private String newTraceId() {
        return UUID.randomUUID().toString();
    }
}
