package com.shopkube.auth.token;

import java.time.Instant;
import java.util.List;

/** A signed token and what the caller needs to know about it. {@code toString} omits the token. */
public record IssuedToken(String token, Instant expiresAt, List<String> roles) {

    public IssuedToken {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "IssuedToken[token=<redacted>, expiresAt=" + expiresAt + ", roles=" + roles + "]";
    }
}
