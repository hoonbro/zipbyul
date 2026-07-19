package com.jipbyul.api.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.announcement.adapter.in.web.AnnouncementStatusParser;
import com.jipbyul.api.announcement.domain.AnnouncementStatus;
import com.jipbyul.api.common.ApiException;
import org.junit.jupiter.api.Test;

class AnnouncementStatusParserTest {

    @Test
    void parsesCaseInsensitivePublicQueryValue() {
        assertThat(AnnouncementStatusParser.parse("open"))
                .isEqualTo(AnnouncementStatus.OPEN);
        assertThat(AnnouncementStatusParser.parse(null)).isNull();
    }

    @Test
    void rejectsUnsupportedPublicQueryValue() {
        assertThatThrownBy(() -> AnnouncementStatusParser.parse("unknown"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("지원하지 않는 status");
    }
}
