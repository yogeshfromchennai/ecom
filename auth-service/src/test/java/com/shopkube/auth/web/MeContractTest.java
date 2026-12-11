package com.shopkube.auth.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.support.TestKeys;
import com.shopkube.auth.support.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

class MeContractTest extends AuthSpringTestBase {

    @Test
    void ac10_me_returns_username_and_roles_for_a_valid_token() throws Exception { // REQ-001 AC-10
        String token = registerAndLogin("alice", "Passw0rdX");
        me(token).andExpect(status().isOk())
                .andExpect(content().json("{\"username\":\"alice\",\"roles\":[\"CUSTOMER\"]}", true));
    }

    @Test
    void ac10_me_reads_identity_from_the_token_not_from_the_store() throws Exception { // REQ-001 AC-10
        String token = TestTokens.valid(clock.instant(), "carol", List.of("ADMIN"));
        me(token).andExpect(status().isOk())
                .andExpect(content().json("{\"username\":\"carol\",\"roles\":[\"ADMIN\"]}", true));
    }

    @Test
    void ac10_me_ignores_identity_hints_in_the_query_string() throws Exception { // REQ-001 AC-10 (no IDOR)
        String token = registerAndLogin("alice", "Passw0rdX");
        mvc.perform(get("/auth/me").param("username", "bob").param("id", "bob")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"username\":\"alice\",\"roles\":[\"CUSTOMER\"]}", true));
    }

    @Test
    void ac11_me_without_authorization_header_is_401() throws Exception { // REQ-001 AC-11
        assertUnauthorized(mvc.perform(get("/auth/me")));
    }

    @Test
    void ac11_me_with_non_bearer_scheme_is_401() throws Exception { // REQ-001 AC-11
        assertUnauthorized(mvc.perform(get("/auth/me").header("Authorization", "Basic YWxpY2U6UGFzc3cwcmRY")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "garbage", "other-key", "expired", "alg-none", "missing-sub",
            "missing-roles", "missing-exp", "role-outside-enum", "empty-roles"})
    void ac11_bad_token_is_401_with_no_cause(String kind) throws Exception { // REQ-001 AC-11 (SEC-2)
        assertUnauthorized(me(badToken(kind)));
    }

    @Test
    void ac11_token_expired_after_login_is_rejected_once_clock_passes_skew() throws Exception { // REQ-001 AC-11
        String token = registerAndLogin("alice", "Passw0rdX");
        clock.advance(Duration.ofHours(1).plusSeconds(61));
        assertUnauthorized(me(token));
    }

    @Test
    void ac11_token_just_expired_within_the_60_second_skew_is_still_accepted() throws Exception { // REQ-001 AC-11
        String token = registerAndLogin("alice", "Passw0rdX");
        clock.advance(Duration.ofHours(1).plusSeconds(30));
        me(token).andExpect(status().isOk());
    }

    @Test
    void ac11_token_is_still_valid_just_before_expiry() throws Exception { // REQ-001 AC-2
        String token = registerAndLogin("alice", "Passw0rdX");
        clock.advance(Duration.ofMinutes(59));
        me(token).andExpect(status().isOk());
    }

    private String badToken(String kind) {
        Instant now = clock.instant();
        List<String> customer = List.of("CUSTOMER");
        return switch (kind) {
            case "malformed" -> "not.a.jwt";
            case "garbage" -> "%%%%";
            case "other-key" -> TestTokens.sign(TestKeys.OTHER_SECRET,
                    TestTokens.claims("alice", customer, now, now.plusSeconds(3600)).build());
            case "expired" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims("alice", customer, now.minusSeconds(7200), now.minusSeconds(120)).build());
            case "alg-none" -> TestTokens.algNone(now, "alice");
            case "missing-sub" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims(null, customer, now, now.plusSeconds(3600)).build());
            case "missing-roles" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims("alice", null, now, now.plusSeconds(3600)).build());
            case "missing-exp" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims("alice", customer, now, null).build());
            case "role-outside-enum" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims("alice", List.of("SUPERUSER"), now, now.plusSeconds(3600)).build());
            case "empty-roles" -> TestTokens.sign(TestKeys.SECRET,
                    TestTokens.claims("alice", List.of(), now, now.plusSeconds(3600)).build());
            default -> throw new IllegalArgumentException(kind);
        };
    }

    private void assertUnauthorized(ResultActions r) throws Exception {
        expectError(r, 401, UNAUTHORIZED_ERROR);
        r.andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("expired"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("signature"))));
    }
}
