package com.jipbyul.api.notification.push;

import java.util.Objects;

public record PushResult(PushOutcome outcome, String failureCode) {

    public PushResult {
        Objects.requireNonNull(outcome, "outcome");
    }

    public static PushResult ok() {
        return new PushResult(PushOutcome.SUCCESS, null);
    }

    public static PushResult retryable(String code) {
        return new PushResult(PushOutcome.RETRYABLE, code);
    }

    public static PushResult permanentDevice(String code) {
        return new PushResult(PushOutcome.PERMANENT_DEVICE, code);
    }

    public static PushResult configuration(String code) {
        return new PushResult(PushOutcome.CONFIGURATION, code);
    }
}
