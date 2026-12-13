package com.shopkube.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.audit.AuthAudit;
import com.shopkube.auth.support.MutableClock;
import com.shopkube.auth.support.TestKeys;
import com.shopkube.auth.user.Role;
import com.shopkube.auth.user.User;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** TokenService with the real encoder and decoder, without a Spring context. */
class TokenIssueTest {

    private final MutableClock clock = new MutableClock();
    private final AuthProperties properties =
            new AuthProperties(new AuthProperties.Jwt(TestKeys.SECRET, 900), 10, null);
    private final JwtConfig config =
            new JwtConfig(properties, new AuthAudit(properties, clock, new SimpleMeterRegistry()));
    private final TokenService tokens = new TokenService(config.jwtEncoder(), clock, properties);
    private final User user = new User("alice", "stored-hash", Set.of(Role.CUSTOMER, Role.ADMIN), MutableClock.START);

    @Test
    void ac2_issued_token_passes_the_service_decoder_with_the_configured_ttl() { // REQ-001 AC-2
        IssuedToken issued = tokens.issue(user);

        Jwt jwt = config.jwtDecoder(clock).decode(issued.token());

        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256").containsEntry("typ", "JWT");
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "roles", "iat", "exp");
        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ADMIN", "CUSTOMER");
        assertThat(jwt.getIssuedAt()).isEqualTo(Instant.parse("2026-12-11T10:00:00Z"));
        assertThat(issued.expiresAt()).isEqualTo(Instant.parse("2026-12-11T10:15:00Z")).isEqualTo(jwt.getExpiresAt());
    }

    @Test
    void br5_issued_token_to_string_omits_the_token() { // REQ-001 BR-5
        IssuedToken issued = tokens.issue(user);

        assertThat(issued.toString()).doesNotContain(issued.token());
    }
}
