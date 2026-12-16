package com.shopkube.cart.security;

import com.shopkube.cart.audit.AuditLog;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Accepts tokens exactly as auth-service does (BR-2, SEC-1; copy of its {@code JwtConfig} rules): HS256 only,
 * 60 s clock skew, {@code exp}, a non-blank {@code sub} and {@code roles} that are all known. A weak or missing
 * {@code JWT_SECRET} refuses startup after one {@code startup_refused} line (AC-16); no message holds the key.
 */
@Configuration
public class JwtConfig {

    static final String SETTING = "JWT_SECRET";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    private static final Set<String> KNOWN_ROLES = Set.of("CUSTOMER", "ADMIN");

    private final SecretKey key;

    public JwtConfig(@Value("${jwt.secret:}") String secret, AuditLog audit) {
        String problem = SecretRules.problemWith(SETTING, secret);
        if (problem != null) {
            audit.startupRefused(SETTING);
            throw new IllegalStateException(problem);
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** HS256 only, so {@code alg=none} and other algorithms are rejected. */
    @Bean
    public JwtDecoder jwtDecoder(ObjectProvider<Clock> clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(CLOCK_SKEW);
        timestamps.setClock(clock.getIfAvailable(Clock::systemUTC));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, requiredClaims()));
        return decoder;
    }

    /** {@link JwtTimestampValidator} accepts a token without {@code exp}, so presence is checked here. */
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
