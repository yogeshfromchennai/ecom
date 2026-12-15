package com.shopkube.cart.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;

/**
 * The token table of the REQ-002 lld (AC-4, SEC-1); the same cases run in cart, order and product.
 * Every token is built relative to {@code now}, the test clock.
 */
public final class TokenCases {

    /** @param token the bearer value; @param accepted whether the service must accept it */
    public record TokenCase(String name, String token, boolean accepted) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final List<String> CUSTOMER = List.of("CUSTOMER");

    private TokenCases() {
    }

    public static List<TokenCase> all(Instant now) {
        Instant later = now.plusSeconds(3600);
        List<TokenCase> cases = new ArrayList<>();
        cases.add(new TokenCase("valid customer", TestTokens.valid(now, "alice", CUSTOMER), true));
        cases.add(new TokenCase("valid admin", TestTokens.valid(now, "alice", List.of("ADMIN")), true));
        cases.add(new TokenCase("expired 30 s (inside skew)", signed(
                TestTokens.claims("alice", CUSTOMER, now.minusSeconds(3600), now.minusSeconds(30))), true));
        cases.add(new TokenCase("expired 90 s", signed(
                TestTokens.claims("alice", CUSTOMER, now.minusSeconds(3600), now.minusSeconds(90))), false));
        cases.add(new TokenCase("not yet valid (nbf in 120 s)", signed(
                TestTokens.claims("alice", CUSTOMER, now, later).notBefore(now.plusSeconds(120))), false));
        cases.add(new TokenCase("bad signature (payload swapped)", TestTokens.tampered(now, "alice", "bob"), false));
        cases.add(new TokenCase("signed by another key", TestTokens.sign(TestKeys.OTHER_SECRET,
                TestTokens.claims("alice", CUSTOMER, now, later).build()), false));
        cases.add(new TokenCase("alg none", TestTokens.algNone(now, "alice"), false));
        cases.add(new TokenCase("HS512", TestTokens.sign(TestKeys.SECRET + TestKeys.OTHER_SECRET, MacAlgorithm.HS512,
                TestTokens.claims("alice", CUSTOMER, now, later).build()), false));
        cases.add(new TokenCase("malformed text", "not-a-token", false));
        cases.add(new TokenCase("malformed three parts", "abc.def.ghi", false));
        cases.add(new TokenCase("missing exp", signed(TestTokens.claims("alice", CUSTOMER, now, null)), false));
        cases.add(new TokenCase("missing sub", signed(TestTokens.claims(null, CUSTOMER, now, later)), false));
        cases.add(new TokenCase("missing roles", signed(TestTokens.claims("alice", null, now, later)), false));
        cases.add(new TokenCase("blank sub", signed(TestTokens.claims("  ", CUSTOMER, now, later)), false));
        cases.add(new TokenCase("empty roles", signed(TestTokens.claims("alice", List.of(), now, later)), false));
        cases.add(new TokenCase("unknown role", signed(
                TestTokens.claims("alice", List.of("SUPERUSER"), now, later)), false));
        cases.add(new TokenCase("mixed roles", signed(
                TestTokens.claims("alice", List.of("CUSTOMER", "SUPERUSER"), now, later)), false));
        cases.add(new TokenCase("roles as string", signed(TestTokens.claims("alice", "CUSTOMER", now, later)), false));
        return cases;
    }

    private static String signed(org.springframework.security.oauth2.jwt.JwtClaimsSet.Builder claims) {
        return TestTokens.sign(TestKeys.SECRET, claims.build());
    }
}
