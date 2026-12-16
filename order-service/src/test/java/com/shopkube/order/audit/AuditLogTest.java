package com.shopkube.order.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.order.OrderServiceApplication;
import com.shopkube.order.support.LogCapture;
import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.OrderTestConfig;
import com.shopkube.order.support.TestKeys;
import com.shopkube.order.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** REQ-002 OPS-7, OPS-9, OPS-10, REL-3, SEC-7: audit events, request id and route log, nothing sensitive. */
@SpringBootTest(classes = {OrderServiceApplication.class, OrderTestConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN})
@AutoConfigureMockMvc
class AuditLogTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    private static List<JsonNode> events(LogCapture logs, String name) throws Exception {
        List<JsonNode> found = new ArrayList<>();
        for (ILoggingEvent e : logs.appEvents()) {
            String message = e.getFormattedMessage();
            if (message.startsWith("{")) {
                JsonNode line = JSON.readTree(message);
                if (name.equals(line.path("event").asText())) {
                    found.add(line);
                }
            }
        }
        return found;
    }

    private void list(String authorization, String requestId) throws Exception {
        MockHttpServletRequestBuilder request = get("/orders/bob-secret-name");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (requestId != null) {
            request.header("X-Request-Id", requestId);
        }
        mvc.perform(request);
    }

    // REQ-002 OPS-7: no credential and a bad token are told apart in the log, never in the response
    @Test
    void authRejectedHasAReason() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            list(null, null);
            list("Bearer " + TestTokens.algNone(MutableClock.START, "alice"), null);

            List<JsonNode> lines = events(logs, "auth_rejected");
            assertThat(lines).extracting(l -> l.get("outcome").asText()).containsExactly("no_credentials", "bad_token");
            assertThat(lines.get(0).get("service").asText()).isEqualTo("order-service");
            assertThat(lines.get(0).hasNonNull("time")).isTrue();
            assertThat(lines.get(0).hasNonNull("requestId")).isTrue();
        }
    }

    // REQ-002 OPS-10, SEC-7: a safe X-Request-Id is kept, an unsafe one is replaced
    @Test
    void requestIdIsKeptOnlyWhenSafe() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            list(null, "req-123-abc");
            list(null, "evil id {\"event\":\"forged\"}");

            List<JsonNode> lines = events(logs, "auth_rejected");
            assertThat(lines.get(0).get("requestId").asText()).isEqualTo("req-123-abc");
            assertThat(lines.get(1).get("requestId").asText())
                    .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
            assertThat(LogCapture.text(logs.events())).doesNotContain("forged");
        }
    }

    // REQ-002 REL-3, SEC-7: the route log has method, route pattern and status, never the raw path
    @Test
    void routeLogHasPatternNotPath() throws Exception {
        String token = "Bearer " + TestTokens.valid(MutableClock.START, "alice", List.of("CUSTOMER"));
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(get("/orders/me").header("Authorization", token));
            mvc.perform(get("/cart/bob-secret-name"));

            List<JsonNode> lines = events(logs, "route");
            assertThat(lines).hasSize(2);
            assertThat(lines.get(0).get("method").asText()).isEqualTo("GET");
            assertThat(lines.get(0).get("route").asText()).isEqualTo("/orders/me");
            assertThat(lines.get(0).get("status").asInt()).isEqualTo(200);
            assertThat(lines.get(1).get("route").asText()).isEqualTo("unmatched");
            assertThat(lines.get(1).get("status").asInt()).isEqualTo(401);
            // The service's own lines only: Spring's DEBUG request log (off in production) quotes paths.
            assertThat(LogCapture.text(logs.appEvents())).doesNotContain("bob-secret-name");
        }
    }

    // REQ-002 REL-3: probes are not written to the route log
    @Test
    void probesAreNotRouteLogged() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(get("/actuator/health"));

            assertThat(events(logs, "route")).isEmpty();
        }
    }

    // REQ-002 SEC-7: a refused request writes no token, header or key to any log
    @Test
    void refusedRequestLeaksNothing() throws Exception {
        String token = TestTokens.sign(TestKeys.OTHER_SECRET, TestTokens.claims("mallory", List.of("ADMIN"),
                MutableClock.START, MutableClock.START.plusSeconds(60)).build());
        try (LogCapture logs = new LogCapture()) {
            list("Bearer " + token, null);

            String everything = LogCapture.text(logs.events());
            assertThat(everything).doesNotContain(token).doesNotContain("mallory")
                    .doesNotContain(TestKeys.SECRET).doesNotContain(TestKeys.OTHER_SECRET)
                    .doesNotContain(TestKeys.SERVICE_TOKEN);
        }
    }
}
