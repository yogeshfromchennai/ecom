package com.shopkube.product.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.product.support.LogCapture;
import com.shopkube.product.support.TestKeys;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** REQ-002 AC-12, SEC-3, OPS-7, SEC-7: the service credential is the only way to reserve. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServiceTokenTest extends SecuritySpringTestBase {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static MockHttpServletRequestBuilder reserve(String path) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content("{\"qty\":1}");
    }

    private ResultActions stockOf(int id) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/products/" + id));
    }

    // REQ-002 AC-12, SEC-3: the right credential reserves
    @Test
    void validServiceTokenReserves() throws Exception {
        mvc.perform(reserve("/products/2/reserve").header(ServiceTokenFilter.HEADER, TestKeys.SERVICE_TOKEN))
                .andExpect(status().isOk());
        stockOf(2).andExpect(jsonPath("$.stock").value(org.hamcrest.Matchers.lessThan(100)));
    }

    // REQ-002 SEC-3, OPS-7: a wrong credential is 401 with its own audit reason and no stock change
    @Test
    void wrongServiceTokenIsUnauthorizedAndLogged() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            expectError(mvc.perform(reserve("/products/1/reserve").header(ServiceTokenFilter.HEADER, "wrong-value")),
                    401, "Unauthorized");
            expectError(mvc.perform(reserve("/products/1/reserve").header(ServiceTokenFilter.HEADER, "")),
                    401, "Unauthorized");

            assertThat(rejectionReasons(logs)).containsExactly("bad_service_token", "bad_service_token");
            assertThat(LogCapture.text(logs.events())).doesNotContain("wrong-value")
                    .doesNotContain(TestKeys.SERVICE_TOKEN);
        }
        expectStockUntouched();
    }

    // REQ-002 SEC-3: a repeated header is refused, not guessed at
    @Test
    void repeatedServiceTokenHeaderIsUnauthorized() throws Exception {
        expectError(mvc.perform(reserve("/products/1/reserve")
                .header(ServiceTokenFilter.HEADER, TestKeys.SERVICE_TOKEN, TestKeys.SERVICE_TOKEN)), 401, "Unauthorized");
        expectStockUntouched();
    }

    // REQ-002 SEC-3: the credential grants reserve only, nothing else
    @Test
    void serviceTokenDoesNotOpenOtherRoutes() throws Exception {
        expectError(mvc.perform(post("/products").contentType(MediaType.APPLICATION_JSON).content("{}")
                .header(ServiceTokenFilter.HEADER, TestKeys.SERVICE_TOKEN)), 401, "Unauthorized");
        expectError(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/products/1/reserve").header(ServiceTokenFilter.HEADER, TestKeys.SERVICE_TOKEN)),
                401, "Unauthorized");
    }

    // REQ-002 AC-12: any Authorization header wins, so the credential beside a user token is still 403
    @Test
    void bearerHeaderWinsOverServiceToken() throws Exception {
        expectError(mvc.perform(reserve("/products/1/reserve").header("Authorization", bearer("alice", "ADMIN"))
                .header(ServiceTokenFilter.HEADER, TestKeys.SERVICE_TOKEN)), 403, "Forbidden");
        expectStockUntouched();
    }

    // REQ-002 OPS-7, SEC-7: reserve_denied is logged once, with a hash and no name
    @Test
    void reserveDeniedIsLoggedWithoutTheName() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(reserve("/products/1/reserve").header("Authorization", bearer("alice-the-shopper", "CUSTOMER")));

            List<JsonNode> lines = events(logs, "reserve_denied");
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).get("usernameHash").asText()).matches("[0-9a-f]{12}");
            assertThat(LogCapture.text(logs.events())).doesNotContain("alice-the-shopper");
        }
    }

    private static List<String> rejectionReasons(LogCapture logs) throws Exception {
        return events(logs, "auth_rejected").stream().map(l -> l.get("outcome").asText()).toList();
    }

    private static List<JsonNode> events(LogCapture logs, String name) throws Exception {
        java.util.ArrayList<JsonNode> found = new java.util.ArrayList<>();
        for (var e : logs.appEvents()) {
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
}
