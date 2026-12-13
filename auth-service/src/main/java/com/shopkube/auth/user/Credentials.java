package com.shopkube.auth.user;

/**
 * Username and password as submitted, not yet validated. It has no roles field, so a client cannot choose a
 * role (BR-3). {@code toString} never prints either value (BR-5).
 */
public record Credentials(String username, String password) {

    @Override
    public String toString() {
        return "Credentials[username=<redacted>, password=<redacted>]";
    }
}
