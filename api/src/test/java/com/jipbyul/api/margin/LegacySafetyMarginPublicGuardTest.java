package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class LegacySafetyMarginPublicGuardTest {

    @Test
    void acceptsOnlyDisabledLegacyPublication() {
        assertThatCode(() -> new LegacySafetyMarginPublicGuard(false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new LegacySafetyMarginPublicGuard(true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must remain false");
    }
}
