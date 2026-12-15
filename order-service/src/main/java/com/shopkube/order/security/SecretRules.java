package com.shopkube.order.security;

import java.nio.charset.StandardCharsets;

/**
 * Startup checks for the signing key and the service credential (AC-16, SEC-4). Each returns why the value is
 * unusable, or null when it is acceptable. A message names the setting, never the value.
 */
public final class SecretRules {

    static final int MIN_BYTES = 32;
    private static final String PLACEHOLDER_WORD = "changeme";

    private SecretRules() {
    }

    /** Why {@code value} cannot be used for {@code setting}, or null. */
    public static String problemWith(String setting, String value) {
        if (value == null || value.isBlank()) {
            return tooShort(setting);
        }
        if (value.equalsIgnoreCase(PLACEHOLDER_WORD) || value.codePoints().distinct().count() == 1) {
            return setting + " must not be a placeholder value (" + tooShort(setting) + ")";
        }
        return value.getBytes(StandardCharsets.UTF_8).length < MIN_BYTES ? tooShort(setting) : null;
    }

    /** As {@link #problemWith} for the service credential, which must also be visible ASCII and not the key. */
    public static String serviceTokenProblem(String token, String jwtSecret) {
        String setting = ServiceCredentialConfig.SETTING;
        String problem = problemWith(setting, token);
        if (problem != null) {
            return problem;
        }
        if (token.chars().anyMatch(c -> c < '!' || c > '~')) {
            return setting + " must use visible ASCII characters only, without spaces";
        }
        if (token.equals(jwtSecret)) {
            return setting + " must differ from JWT_SECRET";
        }
        return null;
    }

    private static String tooShort(String setting) {
        return setting + " must be set and at least " + MIN_BYTES + " bytes";
    }
}
