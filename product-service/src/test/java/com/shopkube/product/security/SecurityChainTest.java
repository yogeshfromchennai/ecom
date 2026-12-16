package com.shopkube.product.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.TestKeys;
import com.shopkube.product.support.TestTokens;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** The deny-by-default chain: public reads and probes, protected reserve, unlisted routes. */
class SecurityChainTest extends SecuritySpringTestBase {

    // REQ-002 AC-11, BR-3: catalogue reads need no token
    @Test
    void publicCatalogueReads() throws Exception {
        mvc.perform(get("/products")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(6));
        mvc.perform(get("/products/3")).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("4K Monitor"));
        mvc.perform(get("/products/999")).andExpect(status().isNotFound());
    }

    // REQ-002 AC-15, BR-3: probes need no token
    @Test
    void probesArePublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    // REQ-002 AC-3 / BR-3: other actuator paths are not open
    @Test
    void otherActuatorPathsNeedAToken() throws Exception {
        expectError(mvc.perform(get("/actuator/env")), 401, "Unauthorized");
        expectError(mvc.perform(get("/actuator/metrics")), 401, "Unauthorized");
    }

    // REQ-002 AC-12: reserve without any credential is 401
    @Test
    void reserveWithoutTokenIsUnauthorized() throws Exception {
        var result = mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"qty\":5}"));

        expectError(result, 401, "Unauthorized");
        result.andExpect(header().string("WWW-Authenticate", "Bearer"));
        expectStockUntouched();
    }

    // REQ-002 AC-12, BR-4: a CUSTOMER or ADMIN token never permits reserve
    @Test
    void reserveWithUserTokenIsForbidden() throws Exception {
        for (String role : List.of("CUSTOMER", "ADMIN")) {
            expectError(mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"qty\":5}").header("Authorization", bearer("alice", role))), 403, "Forbidden");
        }
        expectStockUntouched();
    }

    // REQ-002 SEC-3: no claim grants the reserve authority, whatever it says
    @Test
    void noClaimGrantsServiceReserve() throws Exception {
        MutableClock clock = new MutableClock();
        var claims = TestTokens.claims("order-service", List.of("ADMIN"), clock.instant(),
                clock.instant().plusSeconds(3600))
                .claim("scope", "SERVICE_RESERVE").claim("authorities", List.of("SERVICE_RESERVE"));
        String token = TestTokens.sign(TestKeys.SECRET, claims.build());

        expectError(mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"qty\":5}").header("Authorization", "Bearer " + token)), 403, "Forbidden");
        expectStockUntouched();
    }

    // REQ-002 SEC-3: other methods on the reserve path are denied the same way
    @Test
    void otherMethodsOnReserveAreDenied() throws Exception {
        expectError(mvc.perform(get("/products/1/reserve")), 401, "Unauthorized");
        expectError(mvc.perform(delete("/products/1/reserve").header("Authorization", bearer("alice", "ADMIN"))),
                403, "Forbidden");
    }

    // REQ-002 AC-4, SEC-1: the token is read from the header only
    @Test
    void queryTokenIsRefused() throws Exception {
        String token = bearer("alice", "CUSTOMER").substring("Bearer ".length());

        expectError(mvc.perform(post("/products/1/reserve").param("access_token", token)), 401, "Unauthorized");
        expectError(mvc.perform(get("/cart/me").param("access_token", token)), 401, "Unauthorized");
    }

    // REQ-002 AC-3: a non-bearer scheme is no credential
    @Test
    void basicSchemeIsUnauthorized() throws Exception {
        expectError(mvc.perform(post("/products/1/reserve").header("Authorization", "Basic YWxpY2U6cHc=")),
                401, "Unauthorized");
    }

    // REQ-002 AC-3, BR-3: unlisted routes need a token; with one they do not exist
    @Test
    void unlistedRoutes() throws Exception {
        expectError(mvc.perform(get("/cart/bob")), 401, "Unauthorized");
        expectError(mvc.perform(get("/products/1/extra")), 401, "Unauthorized");
        expectError(mvc.perform(get("/cart/bob").header("Authorization", bearer("alice", "CUSTOMER"))),
                404, "Not found");
    }

    // REQ-002 api.md: Spring's own request errors keep the error shape
    @Test
    void methodNotAllowedKeepsShape() throws Exception {
        expectError(mvc.perform(post("/products").header("Authorization", bearer("alice", "CUSTOMER"))),
                405, "Method not allowed");
    }

    // REQ-002 api.md: a non-numeric product id is a bad request
    @Test
    void badPathIdIsInvalidRequest() throws Exception {
        expectError(mvc.perform(get("/products/abc")), 400, "Invalid request");
    }
}
