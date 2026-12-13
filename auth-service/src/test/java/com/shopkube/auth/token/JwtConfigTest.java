package com.shopkube.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.audit.AuthAudit;
import com.shopkube.auth.support.LogCapture;
import com.shopkube.auth.support.MutableClock;
import com.shopkube.auth.support.TestKeys;
import com.shopkube.auth.support.TestTokens;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtConfigTest {

    private static final String TOO_SHORT = "JWT_SECRET must be set and at least 32 bytes";
    private static final String PLACEHOLDER = "JWT_SECRET must not be a placeholder value";

    private final MutableClock clock = new MutableClock();
    private final Instant now = MutableClock.START;

    private JwtConfig config(String secret) {
        return config(secret, 3600);
    }

    private JwtConfig config(String secret, long ttlSeconds) {
        AuthProperties properties = new AuthProperties(new AuthProperties.Jwt(secret, ttlSeconds), 10, null);
        return new JwtConfig(properties, new AuthAudit(properties, clock, new SimpleMeterRegistry()));
    }

    private JwtDecoder decoder() {
        return config(TestKeys.SECRET).jwtDecoder(clock);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "                                        ", "short-secret-31-bytes-abcdefghi"})
    void ac13_missing_or_short_key_is_refused_with_one_audit_line(String secret) { // REQ-001 AC-13, OPS-6
        try (LogCapture logs = new LogCapture()) {
            assertThatThrownBy(() -> config(secret)).isInstanceOf(IllegalStateException.class).hasMessage(TOO_SHORT);

            assertThat(logs.appWarnings()).hasSize(1);
            assertThat(LogCapture.text(logs.appWarnings())).contains("startup_refused");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"changeme", "ChangeMe", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx", "a"})
    void sec2_placeholder_key_is_refused_with_its_own_message(String secret) { // REQ-001 SEC-2
        assertThatThrownBy(() -> config(secret))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(PLACEHOLDER);
    }

    @Test
    void ac13_refusal_never_prints_the_key() { // REQ-001 AC-13
        String secret = "do-not-print-this-short-key";
        try (LogCapture logs = new LogCapture()) {
            assertThatThrownBy(() -> config(secret)).message().doesNotContain(secret);

            assertThat(LogCapture.text(logs.events())).doesNotContain(secret);
        }
    }

    @Test
    void ac13_key_length_is_counted_in_utf8_bytes() { // REQ-001 AC-13
        // 16 characters, 32 bytes.
        assertThatCode(() -> config("éè".repeat(8))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void br6_non_positive_ttl_is_refused_with_one_audit_line(long ttlSeconds) { // REQ-001 BR-6, OPS-6
        try (LogCapture logs = new LogCapture()) {
            assertThatThrownBy(() -> config(TestKeys.SECRET, ttlSeconds))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("JWT_TTL_SECONDS must be greater than zero");

            assertThat(logs.appWarnings()).hasSize(1);
            assertThat(LogCapture.text(logs.appWarnings())).contains("startup_refused");
        }
    }

    @Test
    void sec2_accepts_a_token_signed_with_the_key() { // REQ-001 SEC-2
        String token = TestTokens.valid(now, "alice", List.of("CUSTOMER", "ADMIN"));

        assertThat(decoder().decode(token).getSubject()).isEqualTo("alice");
    }

    @Test
    void sec2_rejects_alg_none_and_another_key() { // REQ-001 SEC-2
        JwtDecoder decoder = decoder();
        String otherKey = TestTokens.sign(TestKeys.OTHER_SECRET,
                TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(3600)).build());

        assertThatThrownBy(() -> decoder.decode(TestTokens.algNone(now, "alice"))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(otherKey)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode("not-a-token")).isInstanceOf(JwtException.class);
    }

    @Test
    void sec2_rejects_missing_or_invalid_required_claims() { // REQ-001 SEC-2
        Instant exp = now.plusSeconds(3600);
        List<String> customer = List.of("CUSTOMER");

        assertRejected(TestTokens.claims("alice", customer, now, null));
        assertRejected(TestTokens.claims(null, customer, now, exp));
        assertRejected(TestTokens.claims("  ", customer, now, exp));
        assertRejected(TestTokens.claims("alice", null, now, exp));
        assertRejected(TestTokens.claims("alice", List.of(), now, exp));
        assertRejected(TestTokens.claims("alice", List.of("CUSTOMER", "ROOT"), now, exp));
        assertRejected(TestTokens.claims("alice", null, now, exp).claim("roles", "ADMIN"));
    }

    @Test
    void br6_expiry_tolerates_sixty_seconds_of_skew_on_the_injected_clock() { // REQ-001 BR-6
        JwtDecoder decoder = decoder();
        List<String> roles = List.of("CUSTOMER");
        Instant issued = now.minusSeconds(3600);

        decoder.decode(TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", roles, issued, now.minusSeconds(59)).build()));
        assertRejected(TestTokens.claims("alice", roles, issued, now.minusSeconds(61)));
    }

    private void assertRejected(JwtClaimsSet.Builder claims) {
        String token = TestTokens.sign(TestKeys.SECRET, claims.build());
        JwtDecoder decoder = decoder();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }
}
