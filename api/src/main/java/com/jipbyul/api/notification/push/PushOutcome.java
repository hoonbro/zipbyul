package com.jipbyul.api.notification.push;

/** Provider 응답을 delivery 상태와 기기 상태에 독립적으로 반영하기 위한 표준 결과. */
public enum PushOutcome {
    SUCCESS,
    RETRYABLE,
    PERMANENT_DEVICE,
    CONFIGURATION
}
