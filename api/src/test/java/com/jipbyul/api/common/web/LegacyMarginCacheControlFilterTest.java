package com.jipbyul.api.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LegacyMarginCacheControlFilterTest {

    @Test
    void matchesOnlyLegacyMarginPublicSurfaces() {
        assertThat(LegacyMarginCacheControlFilter.isLegacyMarginSurface(
                        "/v1/announcements"))
                .isTrue();
        assertThat(LegacyMarginCacheControlFilter.isLegacyMarginSurface(
                        "/v1/announcements/1"))
                .isTrue();
        assertThat(LegacyMarginCacheControlFilter.isLegacyMarginSurface(
                        "/v1/feed/home"))
                .isTrue();
        assertThat(LegacyMarginCacheControlFilter.isLegacyMarginSurface(
                        "/v1/calendar"))
                .isTrue();
        assertThat(LegacyMarginCacheControlFilter.isLegacyMarginSurface(
                        "/v1/transactions"))
                .isFalse();
    }

    @Test
    void setsNoStoreAndDeprecationHeaders() throws Exception {
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/v1/announcements/1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new LegacyMarginCacheControlFilter()
                .doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Deprecation")).isEqualTo("true");
        assertThat(response.getHeader("Sunset")).isNull();
        assertThat(response.getHeader("Link")).isNull();
    }
}
