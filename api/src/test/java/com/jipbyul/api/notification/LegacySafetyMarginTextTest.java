package com.jipbyul.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LegacySafetyMarginTextTest {

    @Test
    void removesLegacyMarginSuffixAndPreservesGeneralAnnouncementContext() {
        assertThat(LegacySafetyMarginText.redact(
                        "공고 제목 — 강남구 · 안전마진 높음"))
                .isEqualTo("공고 제목 — 강남구");
        assertThat(LegacySafetyMarginText.redact(
                        "공고 제목 — 안전 마진 +1.7억"))
                .isEqualTo("공고 제목");
        assertThat(LegacySafetyMarginText.redact(
                        "공고 제목 · 안전   마진 LOW"))
                .isEqualTo("공고 제목");
    }

    @Test
    void replacesMarginOnlyTextWithSafeGeneralCopy() {
        assertThat(LegacySafetyMarginText.redactOrDefault(
                        "안전마진 HIGH", "공고를 확인해 주세요."))
                .isEqualTo("공고를 확인해 주세요.");
    }
}
