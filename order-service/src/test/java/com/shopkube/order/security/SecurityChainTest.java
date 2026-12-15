package com.shopkube.order.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** The deny-by-default chain: probes public, every other route needs a token, no cause in the answer. */
class SecurityChainTest extends SecuritySpringTestBase {

    // REQ-002 AC-15, BR-3: probes need no token
    @Test
    void probesArePublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    // REQ-002 AC-15: probes ignore a broken Authorization header
    @Test
    void probesIgnoreBrokenAuthorization() throws Exception {
        mvc.perform(get("/actuator/health/liveness").header("Authorization", "Bearer not-a-token"))
                .andExpect(status().isOk());
    }

    // REQ-002 AC-3 / BR-3: other actuator paths are not open
    @Test
    void otherActuatorPathsNeedAToken() throws Exception {
        expectError(mvc.perform(get("/actuator/env")), 401, "Unauthorized");
        expectError(mvc.perform(get("/actuator/metrics")), 401, "Unauthorized");
    }

    // REQ-002 AC-3: order routes without a token are 401 with a Bearer challenge
    @Test
    void orderRoutesWithoutTokenAreUnauthorized() throws Exception {
        var checkout = mvc.perform(post("/orders/alice/checkout"));
        expectError(checkout, 401, "Unauthorized");
        checkout.andExpect(header().string("WWW-Authenticate", "Bearer"));
        expectError(mvc.perform(get("/orders/alice")), 401, "Unauthorized");
    }

    // REQ-002 AC-3: a valid token reaches the controller
    @Test
    void validTokenReachesTheRoute() throws Exception {
        mvc.perform(get("/orders/alice").header("Authorization", bearer("alice", "CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    // REQ-002 AC-4, SEC-1: the token is read from the header only
    @Test
    void queryTokenIsRefused() throws Exception {
        String token = bearer("alice", "CUSTOMER").substring("Bearer ".length());

        expectError(mvc.perform(get("/orders/alice").param("access_token", token)), 401, "Unauthorized");
    }

    // REQ-002 AC-3: a non-bearer scheme is no credential
    @Test
    void basicSchemeIsUnauthorized() throws Exception {
        expectError(mvc.perform(get("/orders/alice").header("Authorization", "Basic YWxpY2U6cHc=")),
                401, "Unauthorized");
    }

    // REQ-002 AC-3, BR-3: unlisted routes need a token; with one they do not exist
    @Test
    void unlistedRoutes() throws Exception {
        expectError(mvc.perform(get("/cart/me")), 401, "Unauthorized");
        expectError(mvc.perform(get("/cart/me").header("Authorization", bearer("alice", "CUSTOMER"))),
                404, "Not found");
    }

    // REQ-002 api.md: Spring's own request errors keep the error shape
    @Test
    void methodNotAllowedKeepsShape() throws Exception {
        expectError(mvc.perform(post("/orders/alice").header("Authorization", bearer("alice", "CUSTOMER"))),
                405, "Method not allowed");
    }
}
