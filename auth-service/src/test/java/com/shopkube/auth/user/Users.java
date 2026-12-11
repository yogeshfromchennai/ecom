package com.shopkube.auth.user;

import java.time.Instant;
import java.util.Set;

/** Test builder for User values. */
public final class Users {

    private Users() {
    }

    public static User customer(String username) {
        return new User(username, "$2a$10$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234", Set.of(Role.CUSTOMER),
                Instant.parse("2026-12-11T09:00:00Z"));
    }
}
