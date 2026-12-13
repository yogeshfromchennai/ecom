package com.shopkube.auth.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopkube.auth.web.RequestIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Request id handling for audit correlation (OPS-7, SEC-8). */
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void a_safe_header_value_is_used() throws Exception { // REQ-001 OPS-7
        String id = "abc-123-" + "x".repeat(56);

        assertThat(idSeenFor(id)).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "x\n{\"event\":\"login\"}", "under_score"})
    void an_unsafe_header_value_is_replaced(String header) throws Exception { // REQ-001 SEC-8
        assertGenerated(idSeenFor(header), header);
    }

    @Test
    void an_over_long_or_missing_header_gets_a_generated_id() throws Exception { // REQ-001 SEC-8
        assertGenerated(idSeenFor("a".repeat(65)), "a".repeat(65));
        assertGenerated(idSeenFor(null), null);
    }

    @Test
    void the_id_is_removed_even_when_the_chain_fails() { // REQ-001 OPS-7
        FilterChain failing = (request, response) -> {
            throw new ServletException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(
                new MockHttpServletRequest(), new MockHttpServletResponse(), failing))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(AuthAudit.REQUEST_ID_KEY)).isNull();
    }

    private String idSeenFor(String header) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (header != null) {
            request.addHeader("X-Request-Id", header);
        }
        AtomicReference<String> seen = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(MDC.get(AuthAudit.REQUEST_ID_KEY)));
        assertThat(MDC.get(AuthAudit.REQUEST_ID_KEY)).isNull();
        return seen.get();
    }

    private static void assertGenerated(String id, String header) {
        assertThat(id).isNotEqualTo(header);
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);
    }
}
