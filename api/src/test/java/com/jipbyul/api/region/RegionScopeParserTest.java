package com.jipbyul.api.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.region.adapter.in.web.RegionScopeParser;
import com.jipbyul.api.region.domain.RegionScope;
import org.junit.jupiter.api.Test;

class RegionScopeParserTest {

    @Test
    void parsesPublicQueryValueAtWebBoundary() {
        assertThat(RegionScopeParser.parse("SEOUL")).isEqualTo(RegionScope.SEOUL);
        assertThat(RegionScopeParser.parse(null)).isNull();
    }

    @Test
    void rejectsUnsupportedPublicQueryValue() {
        assertThatThrownBy(() -> RegionScopeParser.parse("UNKNOWN"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("지원하지 않는 지역범위");
    }
}
