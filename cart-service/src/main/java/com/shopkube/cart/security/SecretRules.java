package com.shopkube.cart.security;

import java.nio.charset.StandardCharsets;

/** Key strength rules (AC-16). A message names the setting and never contains the value. */
public final class SecretRules {

    static final int MIN_BYTES = 32;
    private static final String PLACEHOLDER_WORD = "changeme";

    private SecretRules() {
    }

    /** Why the value is unusable, or null if it is acceptable. */
    public static String problemWith(String setting, String value) {
        String tooShort = setting + " must be set and at least " + MIN_BYTES + " bytes";
        if (value == null || value.isBlank()) {
            return tooShort;
        }
        if (value.equalsIgnoreCase(PLACEHOLDER_WORD) || value.codePoints().distinct().count() == 1) {
            return setting + " must not be a placeholder value (" + tooShort + ")";
        }
        return value.getBytes(StandardCharsets.UTF_8).length < MIN_BYTES ? tooShort : null;
    }
}
