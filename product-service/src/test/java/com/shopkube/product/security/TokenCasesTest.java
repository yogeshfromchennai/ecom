package com.shopkube.product.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.TokenCases;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;

/** REQ-002 AC-4, SEC-1: every token in the shared table, against a reserve route and an unlisted route. */
class TokenCasesTest extends SecuritySpringTestBase {

    static List<TokenCases.Case> cases() {
        return TokenCases.all(MutableClock.START);
    }

    // REQ-002 AC-4: a bad token is 401 with no cause; a good user token is only refused for lack of authority
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void reserveWithToken(TokenCases.Case c) throws Exception {
        var result = mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"qty\":5}").header("Authorization", "Bearer " + c.token()));

        if (c.accepted()) {
            expectError(result, 403, "Forbidden");
        } else {
            expectError(result, 401, "Unauthorized");
            result.andExpect(header().string("WWW-Authenticate", "Bearer"));
        }
        expectStockUntouched();
    }

    // REQ-002 AC-4, SEC-2: an unlisted route needs a valid token; with one it does not exist
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void unlistedRouteWithToken(TokenCases.Case c) throws Exception {
        var result = mvc.perform(get("/cart/me").header("Authorization", "Bearer " + c.token()));

        if (c.accepted()) {
            expectError(result, 404, "Not found");
        } else {
            expectError(result, 401, "Unauthorized");
        }
    }

    // REQ-002 AC-11, BR-3: public reads ignore Authorization, even a broken one
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void publicReadIgnoresToken(TokenCases.Case c) throws Exception {
        mvc.perform(get("/products").header("Authorization", "Bearer " + c.token()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }
}
