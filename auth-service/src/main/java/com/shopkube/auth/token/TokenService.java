package com.shopkube.auth.token;

import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.user.User;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Issues HS256 tokens carrying only {@code sub}, {@code roles}, {@code iat} and {@code exp} (BR-5, BR-6). */
@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final Clock clock;
    private final long ttlSeconds;

    public TokenService(JwtEncoder encoder, Clock clock, AuthProperties properties) {
        this.encoder = encoder;
        this.clock = clock;
        this.ttlSeconds = properties.jwt().ttlSeconds();
    }

    public IssuedToken issue(User user) {
        // Whole seconds, as in the token, so that expiresAt equals exp exactly.
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plusSeconds(ttlSeconds);
        List<String> roles = user.roles().stream().map(Enum::name).sorted().toList();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(user.username())
                .claim("roles", roles)
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, expiresAt, roles);
    }
}
