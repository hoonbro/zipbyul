package com.jipbyul.api.feed;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.margin.application.api.AnnouncementMargin;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeedServiceTest {

    @Test
    void keepsNullPriceCapWhenMarginIsUnavailable() {
        assertThat(FeedService.choosePriceCap(null, null)).isNull();
    }

    @Test
    void usesComputedPriceCapWhenMarginIsAvailable() {
        AnnouncementMargin margin = new AnnouncementMargin(1L, true, false, null, null, 0, null, List.of());

        assertThat(FeedService.choosePriceCap(margin, null)).isTrue();
    }
}
