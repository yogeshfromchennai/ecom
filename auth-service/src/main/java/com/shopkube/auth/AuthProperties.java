package com.shopkube.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under the {@code auth} prefix. Values are bound as-is; the JWT key and BCrypt cost are
 * validated at startup by their consumers. {@code toString} never prints secrets (SEC-2, BR-5).
 */
@ConfigurationProperties("auth")
public record AuthProperties(Jwt jwt, int bcryptCost, Admin admin) {

    public AuthProperties {
        jwt = jwt == null ? new Jwt("", 3600) : jwt;
        admin = admin == null ? new Admin("", "") : admin;
    }

    public record Jwt(String secret, long ttlSeconds) {
        public Jwt {
            secret = secret == null ? "" : secret;
        }

        @Override
        public String toString() {
            return "Jwt[secret=<redacted>, ttlSeconds=" + ttlSeconds + "]";
        }
    }

    public record Admin(String username, String password) {
        public Admin {
            username = username == null ? "" : username;
            password = password == null ? "" : password;
        }

        @Override
        public String toString() {
            return "Admin[username=<redacted>, password=<redacted>]";
        }
    }
}
