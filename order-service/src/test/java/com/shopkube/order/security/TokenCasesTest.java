package com.shopkube.order.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.TokenCases;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** REQ-002 AC-4, SEC-1: every token in the shared table, against a list route and a checkout route. */
class TokenCasesTest extends SecuritySpringTestBase {

    static List<TokenCases.Case> cases() {
        return TokenCases.all(MutableClock.START);
    }

    // REQ-002 AC-4: a bad token is 401 with no cause; a good one is let through
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void listWithToken(TokenCases.Case c) throws Exception {
        var result = mvc.perform(get("/orders/alice").header("Authorization", "Bearer " + c.token()));

        if (c.accepted()) {
            result.andExpect(status().isOk());
        } else {
            expectError(result, 401, "Unauthorized");
            result.andExpect(header().string("WWW-Authenticate", "Bearer"));
        }
    }

    // REQ-002 AC-4: a refused token never reaches checkout, so nothing downstream is called
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void checkoutWithBadToken(TokenCases.Case c) throws Exception {
        if (c.accepted()) {
            return;
        }
        expectError(mvc.perform(post("/orders/alice/checkout").header("Authorization", "Bearer " + c.token())),
                401, "Unauthorized");
    }
}
