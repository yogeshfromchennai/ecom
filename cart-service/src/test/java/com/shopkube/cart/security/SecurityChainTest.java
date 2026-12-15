package com.shopkube.cart.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.cart.support.CartSpringTestBase;
import com.shopkube.cart.support.MutableClock;
import com.shopkube.cart.support.TokenCases;
import com.shopkube.cart.support.TokenCases.TokenCase;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Real chain and decoder: AC-3, AC-4, AC-15, SEC-1. */
class SecurityChainTest extends CartSpringTestBase {

    private static final String UNAUTHORIZED = "{\"error\":\"Unauthorized\"}";

    @Autowired
    private ApplicationContext context;

    static Stream<TokenCase> tokenCases() {
        return TokenCases.all(MutableClock.START).stream();
    }

    /** Every cart route, the removed {user} routes (AC-3: old or new), plus routes that do not exist. */
    static Stream<String> everyRoute() {
        return Stream.of("GET /cart/me", "POST /cart/me/items", "DELETE /cart/me/items/1", "DELETE /cart/me",
                "GET /cart/alice", "POST /cart/alice/items", "DELETE /cart/alice/items/1", "DELETE /cart/alice",
                "GET /orders/alice", "GET /nothing/here");
    }

    private static MockHttpServletRequestBuilder build(String route) {
        String[] parts = route.split(" ");
        MockHttpServletRequestBuilder builder = request(HttpMethod.valueOf(parts[0]), parts[1]);
        return parts[0].equals("POST")
                ? builder.contentType(MediaType.APPLICATION_JSON).content("{\"productId\":1}")
                : builder;
    }

    // REQ-002 AC-4, SEC-1: the TokenCases table; accepted tokens reach the controller, the rest get a bare 401
    @ParameterizedTest(name = "{0}")
    @MethodSource("tokenCases")
    void tokenTable(TokenCase c) throws Exception {
        ResultActions result = mvc.perform(get("/cart/me").header("Authorization", "Bearer " + c.token()));
        if (c.accepted()) {
            result.andExpect(status().isOk());
        } else {
            expectUnauthorized(result);
            verifyNoInteractions(redis);
        }
    }

    // REQ-002 AC-3: no token on any route gives 401 and nothing is read or changed
    @ParameterizedTest(name = "{0}")
    @MethodSource("everyRoute")
    void noTokenIsUnauthorizedOnEveryRoute(String route) throws Exception {
        expectUnauthorized(mvc.perform(build(route)));
        verifyNoInteractions(redis);
    }

    // REQ-002 AC-4: a bad token on any route gives the same 401 and nothing is read or changed
    @ParameterizedTest(name = "{0}")
    @MethodSource("everyRoute")
    void badTokenIsUnauthorizedOnEveryRoute(String route) throws Exception {
        expectUnauthorized(mvc.perform(build(route).header("Authorization", "Bearer abc.def.ghi")));
        verifyNoInteractions(redis);
    }

    // REQ-002 SEC-1: only the Authorization header counts, with the Bearer scheme
    @Test
    void tokenInQueryOrOtherSchemeIsNotAccepted() throws Exception {
        String token = bearer("alice").substring("Bearer ".length());
        expectUnauthorized(mvc.perform(get("/cart/me").param("access_token", token)));
        expectUnauthorized(mvc.perform(get("/cart/me").header("Authorization", "Basic " + token)));
        expectUnauthorized(mvc.perform(get("/cart/me").header("Authorization", token)));
        verifyNoInteractions(redis);
    }

    // REQ-002 AC-4: expiry follows the clock with 60 s skew
    @Test
    void expiryFollowsTheClockWithSixtySecondSkew() throws Exception {
        String token = bearer("alice");
        mvc.perform(get("/cart/me").header("Authorization", token)).andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(3600 + 59));
        mvc.perform(get("/cart/me").header("Authorization", token)).andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(2));
        expectUnauthorized(mvc.perform(get("/cart/me").header("Authorization", token)));
    }

    // REQ-002 AC-15: probes answer without a token, and ignore a broken Authorization header
    @Test
    void probesArePublic() throws Exception {
        for (String path : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            mvc.perform(get(path)).andExpect(status().isOk());
            mvc.perform(get(path).header("Authorization", "Bearer broken")).andExpect(status().isOk());
        }
    }

    // REQ-002 BR-3, SEC-1: other actuator endpoints are not public
    @Test
    void otherActuatorEndpointsRequireAToken() throws Exception {
        expectUnauthorized(mvc.perform(get("/actuator/env")));
        expectUnauthorized(mvc.perform(get("/actuator/metrics")));
    }

    // REQ-002 SEC-1: stateless, no generated user and no cookie
    @Test
    void chainIsStatelessAndHasNoDefaultUser() throws Exception {
        assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
        mvc.perform(get("/cart/me").header("Authorization", bearer("alice")))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    private static void expectUnauthorized(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json(UNAUTHORIZED, true));
    }
}
