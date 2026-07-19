package com.jipbyul.api.notification;

import static com.jipbyul.api.notification.domain.DeliveryDecision.DIGEST;
import static com.jipbyul.api.notification.domain.DeliveryDecision.IGNORE;
import static com.jipbyul.api.notification.domain.DeliveryDecision.IMMEDIATE;
import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.notification.domain.DeliveryDecision;
import com.jipbyul.api.notification.domain.NotificationPolicy;
import org.junit.jupiter.api.Test;

/** 알림 강도 × 점수 × 이벤트유형별 즉시/요약/무시 판정 (기획안 6장·7장). */
class NotificationDispatcherDecideTest {

    private static DeliveryDecision decide(String eventType, String alertLevel, boolean txOptin,
                                  boolean regionMatch, int finalScore) {
        return NotificationPolicy.decide(
                eventType, alertLevel, txOptin, regionMatch, false,
                eventType.startsWith("APPLICATION") || eventType.startsWith("ANNOUNCEMENT"),
                finalScore);
    }

    private static DeliveryDecision decideTransaction(boolean txOptin, boolean narrowMatch, int finalScore) {
        return NotificationPolicy.decide(
                "TRANSACTION_NEW", "ALL", txOptin, true, narrowMatch, true, finalScore);
    }

    @Test
    void allLevelAlwaysImmediate() {
        assertThat(decide("ANNOUNCEMENT_NEW", "ALL", false, true, 0)).isEqualTo(IMMEDIATE);
        assertThat(decide("RATE_DECISION", "ALL", false, true, 8)).isEqualTo(IMMEDIATE);
    }

    @Test
    void importantOnlyGatesOnScoreFour() {
        assertThat(decide("ANNOUNCEMENT_NEW", "IMPORTANT_ONLY", false, true, 4)).isEqualTo(IMMEDIATE);
        assertThat(decide("ANNOUNCEMENT_NEW", "IMPORTANT_ONLY", false, true, 3)).isEqualTo(DIGEST);
    }

    @Test
    void deadlineOnlyImmediateOnlyForDeadlineEvent() {
        assertThat(decide("APPLICATION_DEADLINE", "DEADLINE_ONLY", false, true, 1)).isEqualTo(IMMEDIATE);
        assertThat(decide("APPLICATION_START", "DEADLINE_ONLY", false, true, 9)).isEqualTo(DIGEST);
    }

    @Test
    void locationBoundAnnouncementNeedsRegionMatchForImmediatePush() {
        assertThat(decide("APPLICATION_DEADLINE", "ALL", false, false, 10)).isEqualTo(DIGEST);
        assertThat(decide("APPLICATION_DEADLINE", "IMPORTANT_ONLY", false, false, 10))
                .isEqualTo(DIGEST);
        assertThat(decide("APPLICATION_DEADLINE", "REGION_ONLY", false, false, 10))
                .isEqualTo(IGNORE);
    }

    @Test
    void regionOnlyIgnoresNonMatchingRegion() {
        assertThat(decide("ANNOUNCEMENT_NEW", "REGION_ONLY", false, false, 9)).isEqualTo(IGNORE);
        assertThat(decide("ANNOUNCEMENT_NEW", "REGION_ONLY", false, true, 4)).isEqualTo(IMMEDIATE);
        assertThat(decide("ANNOUNCEMENT_NEW", "REGION_ONLY", false, true, 3)).isEqualTo(DIGEST);
    }

    @Test
    void dailyDigestOnlyAlwaysDigest() {
        assertThat(decide("APPLICATION_DEADLINE", "DAILY_DIGEST_ONLY", false, true, 10)).isEqualTo(DIGEST);
    }

    @Test
    void transactionImmediateNeedsOptinNarrowMatchAndScoreFour() {
        assertThat(decideTransaction(true, true, 4)).isEqualTo(IMMEDIATE);
        assertThat(decideTransaction(true, false, 9)).isEqualTo(DIGEST);
        assertThat(decideTransaction(false, true, 9)).isEqualTo(DIGEST);
        assertThat(decideTransaction(true, true, 3)).isEqualTo(DIGEST);
    }

    @Test
    void unknownAlertLevelFallsBackToDigest() {
        assertThat(decide("ANNOUNCEMENT_NEW", "SOMETHING_NEW", false, true, 9)).isEqualTo(DIGEST);
    }
}
