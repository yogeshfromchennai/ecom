package com.shopkube.cart.support;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Independent JWT encoder used to mint good tokens and forge bad ones (same as auth-service's helper). */
public final class TestTokens {

    private TestTokens() {
    }

    public static JwtClaimsSet.Builder claims(String sub, Object roles, Instant iat, Instant exp) {
        JwtClaimsSet.Builder b = JwtClaimsSet.builder().issuedAt(iat);
        if (exp != null) {
            b.expiresAt(exp);
        }
        if (sub != null) {
            b.subject(sub);
        }
        if (roles != null) {
            b.claim("roles", roles);
        }
        return b;
    }

    public static String sign(String secret, MacAlgorithm algorithm, JwtClaimsSet claims) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<SecurityContext>(secret.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(algorithm).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public static String sign(String secret, JwtClaimsSet claims) {
        return sign(secret, MacAlgorithm.HS256, claims);
    }

    public static String valid(Instant now, String sub, List<String> roles) {
        return sign(TestKeys.SECRET, claims(sub, roles, now, now.plusSeconds(3600)).build());
    }

    /** Unsigned token with alg=none. */
    public static String algNone(Instant now, String sub) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = enc.encodeToString(("{\"sub\":\"" + sub + "\",\"roles\":[\"ADMIN\"],\"exp\":"
                + now.plusSeconds(3600).getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".";
    }

    /** A good token whose payload is replaced by another user's, keeping the old signature. */
    public static String tampered(Instant now, String sub, String otherSub) {
        String[] parts = valid(now, sub, List.of("CUSTOMER")).split("\\.");
        String other = valid(now, otherSub, List.of("CUSTOMER")).split("\\.")[1];
        return parts[0] + "." + other + "." + parts[2];
    }
}
