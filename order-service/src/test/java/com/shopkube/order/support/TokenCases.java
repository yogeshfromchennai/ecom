package com.shopkube.order.support;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * REQ-002 AC-4 and SEC-1: the token table of lld.md. Each service keeps its own copy of this table, and the
 * copies must be kept in step by hand. {@code accepted} says whether the verifier must let the token through;
 * everything else is a 401.
 */
public final class TokenCases {

    public record Case(String name, String token, boolean accepted) {
        @Override
        public String toString() {
            return name;
        }
    }

    private TokenCases() {
    }

    /** All cases, built against the test clock's {@code now}. */
    public static List<Case> all(Instant now) {
        Instant exp = now.plusSeconds(3600);
        List<String> customer = List.of("CUSTOMER");
        List<Case> cases = new ArrayList<>();

        cases.add(new Case("valid customer", TestTokens.valid(now, "alice", customer), true));
        cases.add(new Case("valid admin", TestTokens.valid(now, "alice", List.of("ADMIN")), true));
        cases.add(new Case("valid both roles", TestTokens.valid(now, "alice", List.of("CUSTOMER", "ADMIN")), true));
        cases.add(new Case("expired 30 s (inside skew)", signed(
                TestTokens.claims("alice", customer, now.minusSeconds(3600), now.minusSeconds(30))), true));
        cases.add(new Case("expired 90 s", signed(
                TestTokens.claims("alice", customer, now.minusSeconds(3600), now.minusSeconds(90))), false));
        cases.add(new Case("nbf in the future", signed(
                TestTokens.claims("alice", customer, now, exp).notBefore(now.plusSeconds(3600))), false));
        cases.add(new Case("tampered signature", tamper(TestTokens.valid(now, "alice", customer)), false));
        cases.add(new Case("signed with another key", TestTokens.sign(TestKeys.OTHER_SECRET,
                TestTokens.claims("alice", customer, now, exp).build()), false));
        cases.add(new Case("alg none", TestTokens.algNone(now, "alice"), false));
        cases.add(new Case("HS512 with the right key", hs512(now), false));
        cases.add(new Case("malformed", "not-a-token", false));
        cases.add(new Case("three empty-ish parts", "a.b.c", false));
        cases.add(new Case("missing exp", signed(TestTokens.claims("alice", customer, now, null)), false));
        cases.add(new Case("missing sub", signed(TestTokens.claims(null, customer, now, exp)), false));
        cases.add(new Case("blank sub", signed(TestTokens.claims("  ", customer, now, exp)), false));
        cases.add(new Case("missing roles", signed(TestTokens.claims("alice", null, now, exp)), false));
        cases.add(new Case("empty roles", signed(TestTokens.claims("alice", List.of(), now, exp)), false));
        cases.add(new Case("unknown role", signed(TestTokens.claims("alice", List.of("ROOT"), now, exp)), false));
        cases.add(new Case("mixed known and unknown roles", signed(
                TestTokens.claims("alice", List.of("CUSTOMER", "ROOT"), now, exp)), false));
        cases.add(new Case("roles as a string", signed(
                TestTokens.claims("alice", null, now, exp).claim("roles", "ADMIN")), false));
        return cases;
    }

    private static String signed(org.springframework.security.oauth2.jwt.JwtClaimsSet.Builder claims) {
        return TestTokens.sign(TestKeys.SECRET, claims.build());
    }

    private static String tamper(String token) {
        int i = token.length() - 6;
        char replacement = token.charAt(i) == 'A' ? 'B' : 'A';
        return token.substring(0, i) + replacement + token.substring(i + 1);
    }

    /** Built by hand: the encoder refuses HS512 with a 48-byte key. */
    private static String hs512(Instant now) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"HS512\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = enc.encodeToString(("{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"],\"exp\":"
                + now.plusSeconds(3600).getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
        String input = header + "." + payload;
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return input + "." + enc.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
