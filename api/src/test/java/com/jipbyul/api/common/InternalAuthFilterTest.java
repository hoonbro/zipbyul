package com.jipbyul.api.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.common.web.InternalAuthFilter;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalAuthFilterTest {

    @Test
    void rejectsInternalRequestWhenServerTokenIsNotConfigured() throws Exception {
        InternalAuthFilter filter = new InternalAuthFilter("");
        MockHttpServletRequest request = internalRequest();
        request.addHeader("X-Internal-Token", "attacker-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsString()).contains("UNAUTHORIZED").doesNotContain("attacker-token");
        assertThat(called).isFalse();
    }

    @Test
    void rejectsMissingOrWrongToken() throws Exception {
        InternalAuthFilter filter = new InternalAuthFilter("expected-token");

        for (String supplied : new String[] {null, "wrong-token"}) {
            MockHttpServletRequest request = internalRequest();
            if (supplied != null) {
                request.addHeader("X-Internal-Token", supplied);
            }
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();

            filter.doFilter(request, response, (req, res) -> called.set(true));

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(called).isFalse();
        }
    }

    @Test
    void allowsExactTokenAndDoesNotFilterPublicPath() throws Exception {
        InternalAuthFilter filter = new InternalAuthFilter("expected-token");
        MockHttpServletRequest internal = internalRequest();
        internal.addHeader("X-Internal-Token", "expected-token");
        AtomicBoolean internalCalled = new AtomicBoolean();

        filter.doFilter(internal, new MockHttpServletResponse(),
                (req, res) -> internalCalled.set(true));

        MockHttpServletRequest publicRequest = new MockHttpServletRequest("GET", "/v1/announcements");
        AtomicBoolean publicCalled = new AtomicBoolean();
        filter.doFilter(publicRequest, new MockHttpServletResponse(),
                (req, res) -> publicCalled.set(true));

        assertThat(internalCalled).isTrue();
        assertThat(publicCalled).isTrue();
    }

    private MockHttpServletRequest internalRequest() {
        return new MockHttpServletRequest("GET", "/internal/margin/shadow");
    }
}
