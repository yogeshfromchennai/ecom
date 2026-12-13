package com.shopkube.auth.user;

import java.time.Instant;
import java.util.Set;

/**
 * A stored account. {@code username} is already normalised (BR-1). {@code toString} omits the hash (BR-5) and
 * the username (PII), so a logged user leaks neither.
 */
public record User(String username, String passwordHash, Set<Role> roles, Instant createdAt) {

    public User {
        roles = Set.copyOf(roles);
    }

    @Override
    public String toString() {
        return "User[username=<redacted>, passwordHash=<redacted>, roles=" + roles + ", createdAt=" + createdAt + "]";
    }
}
