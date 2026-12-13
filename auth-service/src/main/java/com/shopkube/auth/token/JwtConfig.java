package com.shopkube.auth.token;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.audit.AuthAudit;
import com.shopkube.auth.user.Role;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * The HS256 key, encoder and decoder. A weak or missing {@code JWT_SECRET} (AC-13, SEC-2) or a
 * {@code JWT_TTL_SECONDS} that is not positive refuses startup after one {@code startup_refused} audit line;
 * no message ever contains the key.
 */
@Configuration
public class JwtConfig {

    private static final int MIN_KEY_BYTES = 32;
    private static final String PLACEHOLDER_WORD = "changeme";
    private static final String TOO_SHORT = "JWT_SECRET must be set and at least 32 bytes";
    /** Distinct from {@link #TOO_SHORT} (OPS-6) while still telling the operator the requirement. */
    private static final String PLACEHOLDER = "JWT_SECRET must not be a placeholder value (" + TOO_SHORT + ")";
    private static final String BAD_TTL = "JWT_TTL_SECONDS must be greater than zero";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    private static final Set<String> KNOWN_ROLES =
            Arrays.stream(Role.values()).map(Role::name).collect(Collectors.toUnmodifiableSet());

    private final SecretKey key;

    public JwtConfig(AuthProperties properties, AuthAudit audit) {
        String secret = properties.jwt().secret();
        String problem = problemWith(secret);
        if (problem == null && properties.jwt().ttlSeconds() <= 0) {
            // Such tokens would be expired when issued.
            problem = BAD_TTL;
        }
        if (problem != null) {
            audit.startupRefused();
            throw new IllegalStateException(problem);
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    @Bean
    public JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    /** Accepts HS256 only, so {@code alg=none} and other algorithms are rejected. */
    @Bean
    public JwtDecoder jwtDecoder(Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(CLOCK_SKEW);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, requiredClaims()));
        return decoder;
    }

    /** Why the secret is unusable, or null if it is acceptable. */
    private static String problemWith(String secret) {
        if (secret.isBlank()) {
            return TOO_SHORT;
        }
        if (secret.equalsIgnoreCase(PLACEHOLDER_WORD) || secret.codePoints().distinct().count() == 1) {
            return PLACEHOLDER;
        }
        return secret.getBytes(StandardCharsets.UTF_8).length < MIN_KEY_BYTES ? TOO_SHORT : null;
    }

    /** {@link JwtTimestampValidator} accepts a token without {@code exp}, so presence is checked here (SEC-2). */
    private static OAuth2TokenValidator<Jwt> requiredClaims() {
        OAuth2Error error = new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Required claims are invalid", null);
        return jwt -> {
            String subject = jwt.getSubject();
            boolean valid = jwt.getExpiresAt() != null
                    && subject != null && !subject.isBlank()
                    && hasKnownRoles(jwt.getClaims().get("roles"));
            return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(error);
        };
    }

    private static boolean hasKnownRoles(Object claim) {
        return claim instanceof Collection<?> roles
                && !roles.isEmpty()
                && roles.stream().allMatch(role -> role instanceof String name && KNOWN_ROLES.contains(name));
    }
}
