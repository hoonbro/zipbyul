package com.jipbyul.api.margin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** legacy 안전마진 공개를 영구적으로 fail-closed 상태에 둔다. */
@Component
public final class LegacySafetyMarginPublicGuard {

    public LegacySafetyMarginPublicGuard(
            @Value("${safety-margin.legacy-public-enabled:false}") boolean enabled) {
        if (enabled) {
            throw new IllegalStateException(
                    "SAFETY_MARGIN_LEGACY_PUBLIC_ENABLED must remain false");
        }
    }
}
