package com.shopkube.auth.support;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Independent JWT encoder/decoder used to verify what auth-service issues and to forge bad tokens. */
public final class TestTokens {

    private TestTokens() {
    }

    /** Second decoder built from the test key; skips time checks so assertions can inspect claims. */
    public static Jwt decode(String token) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(new SecretKeySpec(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(t -> OAuth2TokenValidatorResult.success());
        return decoder.decode(token);
    }

    public static JwtClaimsSet.Builder claims(String sub, List<String> roles, Instant iat, Instant exp) {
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

    public static String sign(String secret, JwtClaimsSet claims) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<SecurityContext>(secret.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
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
}
