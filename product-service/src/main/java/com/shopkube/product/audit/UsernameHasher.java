package com.shopkube.product.audit;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pseudonymises usernames for the audit log (SEC-7), as auth-service does: a keyed HMAC derived from the signing
 * secret with a fixed label, so the same user has the same hash in every service.
 */
final class UsernameHasher {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String KEY_LABEL = "audit-v1";
    private static final int HASH_BYTES = 6;

    private final SecretKeySpec key;

    /** @param secret the signing secret; must not be empty */
    UsernameHasher(String secret) {
        SecretKeySpec root = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.key = new SecretKeySpec(hmac(root, KEY_LABEL), ALGORITHM);
    }

    /** Returns 12 hex characters; the username is lower-cased first. */
    String hash(String username) {
        byte[] mac = hmac(key, username.toLowerCase(Locale.ROOT));
        return HexFormat.of().formatHex(mac, 0, HASH_BYTES);
    }

    private static byte[] hmac(SecretKeySpec key, String input) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(ALGORITHM + " is not available", e);
        }
    }
}
