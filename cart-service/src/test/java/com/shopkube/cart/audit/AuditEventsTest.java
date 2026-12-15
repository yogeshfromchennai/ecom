package com.shopkube.cart.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.cart.support.CartSpringTestBase;
import com.shopkube.cart.support.LogCapture;
import com.shopkube.cart.support.TestKeys;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** OPS-7 (auth_rejected), OPS-10 (request id), REL-3 (route log), SEC-7 (nothing sensitive logged). */
class AuditEventsTest extends CartSpringTestBase {

    // REQ-002 OPS-7: no token is logged as no_credentials, with a request id
    @Test
    void missingTokenIsLoggedAsNoCredentials() throws Exception {
        mvc.perform(get("/cart/bob")).andExpect(status().isUnauthorized());

        List<String> lines = logs.audit("auth_rejected");
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).contains("\"outcome\":\"no_credentials\"", "\"service\":\"cart-service\"")
                .containsPattern("\"requestId\":\"[0-9a-f-]{36}\"");
    }

    // REQ-002 OPS-7, SEC-7: a bad token is logged as bad_token and nothing of it reaches the log
    @Test
    void badTokenIsLoggedWithoutTheTokenOrTheUser() throws Exception {
        String header = bearer("bob");
        String token = header.substring("Bearer ".length());
        clock.advance(Duration.ofDays(1));

        mvc.perform(get("/cart/bob").header("Authorization", header)).andExpect(status().isUnauthorized());

        assertThat(logs.audit("auth_rejected")).singleElement().asString().contains("\"outcome\":\"bad_token\"");
        String everything = LogCapture.text(logs.events());
        assertThat(everything).doesNotContain(token, "Bearer", "bob", TestKeys.SECRET);
    }

    // REQ-002 OPS-10: a safe client request id is kept, an unsafe one is replaced
    @Test
    void requestIdIsKeptWhenSafeAndReplacedWhenNot() throws Exception {
        mvc.perform(get("/cart/alice").header("X-Request-Id", "abc-123-DEF"));
        mvc.perform(get("/cart/alice").header("X-Request-Id", "bad id\"},{\"event\":\"forged"));

        List<String> lines = logs.audit("auth_rejected");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).contains("\"requestId\":\"abc-123-DEF\"");
        assertThat(lines.get(1)).containsPattern("\"requestId\":\"[0-9a-f-]{36}\"").doesNotContain("forged");
    }

    // REQ-002 REL-3: the route log names the pattern and status, never the path, user or token
    @Test
    void routeLogHasPatternAndStatusButNoUser() throws Exception {
        mvc.perform(get("/cart/alice").header("Authorization", bearer("alice"))).andExpect(status().isOk());
        mvc.perform(get("/cart/alice")).andExpect(status().isUnauthorized());

        List<String> lines = logs.audit("request");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).contains("\"method\":\"GET\"", "\"route\":\"/cart/{user}\"", "\"status\":200");
        assertThat(lines.get(1)).contains("\"route\":\"unmatched\"", "\"status\":401");
        assertThat(String.join("\n", lines)).doesNotContain("alice");
    }

    // REQ-002 REL-3: probes are not logged
    @Test
    void probesAreNotRouteLogged() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        assertThat(logs.audit("request")).isEmpty();
    }
}
