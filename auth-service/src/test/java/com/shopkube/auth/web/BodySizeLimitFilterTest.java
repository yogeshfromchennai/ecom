package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The body cap for requests whose size is not announced, which MockMvc does not produce. */
class BodySizeLimitFilterTest {

    private final BodySizeLimitFilter filter = new BodySizeLimitFilter();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final AtomicReference<String> seen = new AtomicReference<>();

    @Test
    void rejects_an_unannounced_body_over_the_cap_before_the_chain() throws Exception { // REQ-001 SEC-9
        run(unannounced("x".repeat(1025)));

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).isEqualTo("{\"error\":\"Request too large\"}");
        assertThat(seen.get()).isNull();
    }

    @Test
    void passes_a_body_of_exactly_the_cap_on_unchanged() throws Exception { // REQ-001 SEC-9
        String body = "y".repeat(1024);

        run(unannounced(body));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(seen.get()).isEqualTo(body);
    }

    private void run(MockHttpServletRequest request) throws Exception {
        filter.doFilter(request, response, (req, res) -> seen.set(read((HttpServletRequest) req)));
    }

    private static String read(HttpServletRequest request) throws IOException {
        return new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static MockHttpServletRequest unannounced(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/register") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
