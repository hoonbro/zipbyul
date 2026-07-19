package com.jipbyul.api.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.firebase.ErrorCode;
import com.google.firebase.messaging.MessagingErrorCode;
import com.jipbyul.api.notification.domain.PushOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PushProviderOutcomeTest {

    @Test
    void fcmUnregisteredIsPermanentDeviceFailure() {
        assertThat(FcmPushSender.classify(MessagingErrorCode.UNREGISTERED, ErrorCode.NOT_FOUND).outcome())
                .isEqualTo(PushOutcome.PERMANENT_DEVICE);
    }

    @Test
    void fcmUnavailableIsRetryable() {
        assertThat(FcmPushSender.classify(MessagingErrorCode.UNAVAILABLE, ErrorCode.UNAVAILABLE).outcome())
                .isEqualTo(PushOutcome.RETRYABLE);
    }

    @Test
    void fcmAuthenticationFailureIsConfiguration() {
        assertThat(FcmPushSender.classify(null, ErrorCode.UNAUTHENTICATED).outcome())
                .isEqualTo(PushOutcome.CONFIGURATION);
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 425, 429, 500, 503})
    void webPushTransientHttpFailuresAreRetryable(int status) {
        assertThat(WebPushSender.classifyHttpStatus(status).outcome())
                .isEqualTo(PushOutcome.RETRYABLE);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 410})
    void webPushExpiredSubscriptionIsPermanent(int status) {
        assertThat(WebPushSender.classifyHttpStatus(status).outcome())
                .isEqualTo(PushOutcome.PERMANENT_DEVICE);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403})
    void webPushCommonRequestFailuresAreConfiguration(int status) {
        assertThat(WebPushSender.classifyHttpStatus(status).outcome())
                .isEqualTo(PushOutcome.CONFIGURATION);
    }
}
