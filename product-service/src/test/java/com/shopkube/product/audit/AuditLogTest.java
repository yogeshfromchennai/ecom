package com.shopkube.product.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.product.ProductServiceApplication;
import com.shopkube.product.support.LogCapture;
import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.ProductTestConfig;
import com.shopkube.product.support.TestKeys;
import com.shopkube.product.support.TestTokens;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** REQ-002 OPS-7, OPS-10, REL-3, SEC-7: audit events, request id and route log, with nothing sensitive in them. */
@SpringBootTest(classes = {ProductServiceApplication.class, ProductTestConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN})
@AutoConfigureMockMvc
class AuditLogTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    private static List<JsonNode> events(LogCapture logs, String name) throws Exception {
        java.util.ArrayList<JsonNode> found = new java.util.ArrayList<>();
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

    private void reserve(String authorization, String requestId) throws Exception {
        var request = post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":1}");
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
            reserve(null, null);
            reserve("Bearer " + TestTokens.algNone(MutableClock.START, "alice"), null);

            List<JsonNode> lines = events(logs, "auth_rejected");
            assertThat(lines).extracting(l -> l.get("outcome").asText()).containsExactly("no_credentials", "bad_token");
            assertThat(lines.get(0).get("service").asText()).isEqualTo("product-service");
            assertThat(lines.get(0).hasNonNull("time")).isTrue();
            assertThat(lines.get(0).hasNonNull("requestId")).isTrue();
        }
    }

    // REQ-002 OPS-7, SEC-7: a user token on reserve logs a hashed user name, never the name or the token
    @Test
    void reserveDeniedLogsOnlyAHash() throws Exception {
        String token = TestTokens.valid(MutableClock.START, "alice-the-shopper", List.of("CUSTOMER"));
        try (LogCapture logs = new LogCapture()) {
            reserve("Bearer " + token, null);

            List<JsonNode> lines = events(logs, "reserve_denied");
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).get("usernameHash").asText()).matches("[0-9a-f]{12}");
            String everything = LogCapture.text(logs.events());
            assertThat(everything).doesNotContain("alice-the-shopper").doesNotContain(token)
                    .doesNotContain(TestKeys.SECRET);
        }
    }

    // REQ-002 OPS-10, SEC-7: a safe X-Request-Id is kept, an unsafe one is replaced
    @Test
    void requestIdIsKeptOnlyWhenSafe() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            reserve(null, "req-123-abc");
            reserve(null, "evil id {\"event\":\"forged\"}");

            List<JsonNode> lines = events(logs, "auth_rejected");
            assertThat(lines.get(0).get("requestId").asText()).isEqualTo("req-123-abc");
            assertThat(lines.get(1).get("requestId").asText()).matches(
                    Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").pattern());
            assertThat(LogCapture.text(logs.events())).doesNotContain("forged");
        }
    }

    // REQ-002 REL-3, SEC-7: the route log has method, route pattern and status, never the raw path
    @Test
    void routeLogHasPatternNotPath() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(get("/products/3"));
            mvc.perform(get("/cart/bob"));

            List<JsonNode> lines = events(logs, "route");
            assertThat(lines).hasSize(2);
            assertThat(lines.get(0).get("method").asText()).isEqualTo("GET");
            assertThat(lines.get(0).get("route").asText()).isEqualTo("/products/{id}");
            assertThat(lines.get(0).get("status").asInt()).isEqualTo(200);
            assertThat(lines.get(1).get("route").asText()).isEqualTo("unmatched");
            assertThat(lines.get(1).get("status").asInt()).isEqualTo(401);
            assertThat(LogCapture.text(logs.events())).doesNotContain("bob");
        }
    }

    // REQ-002 SEC-7: a refused request writes no token, header or key to any log
    @Test
    void refusedRequestLeaksNothing() throws Exception {
        String token = TestTokens.sign(TestKeys.OTHER_SECRET, TestTokens.claims("mallory", List.of("ADMIN"),
                MutableClock.START, MutableClock.START.plusSeconds(60)).build());
        try (LogCapture logs = new LogCapture()) {
            reserve("Bearer " + token, null);

            String everything = LogCapture.text(logs.events());
            assertThat(everything).doesNotContain(token).doesNotContain("mallory")
                    .doesNotContain(TestKeys.SECRET).doesNotContain(TestKeys.OTHER_SECRET);
        }
    }
}
