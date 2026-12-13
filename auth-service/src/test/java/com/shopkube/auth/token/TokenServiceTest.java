package com.shopkube.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.support.TestTokens;
import com.shopkube.auth.user.Credentials;
import com.shopkube.auth.user.User;
import com.shopkube.auth.user.UserService;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;

class TokenServiceTest extends AuthSpringTestBase {

    @Autowired
    private TokenService tokens;
    @Autowired
    private UserService users;

    @Test
    void ac2_issue_sets_sub_roles_and_one_hour_expiry_truncated_to_seconds() { // REQ-001 AC-2
        users.register(new Credentials("alice", "Passw0rdX"));
        User alice = store.peek("alice").orElseThrow();

        IssuedToken issued = tokens.issue(alice);

        Jwt jwt = TestTokens.decode(issued.token());
        assertThat(String.valueOf(jwt.getHeaders().get("alg"))).isEqualTo("HS256");
        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
        // clock starts at 10:00:00.500Z: iat truncates to :00, exp is exactly one hour later (BR-6)
        assertThat(jwt.getIssuedAt()).isEqualTo(Instant.parse("2026-12-11T10:00:00Z"));
        assertThat(jwt.getExpiresAt()).isEqualTo(Instant.parse("2026-12-11T11:00:00Z"));
        assertThat(issued.expiresAt()).isEqualTo(jwt.getExpiresAt());
        assertThat(issued.roles()).containsExactly("CUSTOMER");
    }

    @Test
    void ac2_expiry_follows_the_injected_clock() { // REQ-001 AC-2
        users.register(new Credentials("alice", "Passw0rdX"));
        clock.advance(Duration.ofMinutes(30));

        IssuedToken issued = tokens.issue(store.peek("alice").orElseThrow());

        assertThat(issued.expiresAt()).isEqualTo(Instant.parse("2026-12-11T11:30:00Z"));
    }

    @Test
    void ac12_admin_token_carries_the_admin_role() { // REQ-001 AC-12
        users.seedAdmin("admin", "Adm1nPassw0rd");

        IssuedToken issued = tokens.issue(store.peek("admin").orElseThrow());

        assertThat(issued.roles()).containsExactly("ADMIN");
        assertThat(TestTokens.decode(issued.token()).getClaimAsStringList("roles")).containsExactly("ADMIN");
    }

    @Test
    void ac8_token_claims_exclude_password_and_hash() { // REQ-001 AC-8
        users.register(new Credentials("alice", "Passw0rdX"));
        User alice = store.peek("alice").orElseThrow();

        Jwt jwt = TestTokens.decode(tokens.issue(alice).token());

        assertThat(jwt.getClaims().toString()).doesNotContain("Passw0rdX").doesNotContain(alice.passwordHash());
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "roles", "iat", "exp");
    }
}
