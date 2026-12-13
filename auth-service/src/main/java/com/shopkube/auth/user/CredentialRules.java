package com.shopkube.auth.user;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** The username (BR-1) and password (BR-2) rules, shared by registration, login and the admin seed. */
final class CredentialRules {

    /** The charset excludes Redis key delimiters and whitespace. */
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,32}");
    private static final int MIN_PASSWORD_CHARS = 8;
    /** BCrypt limit. It counts bytes, so this also bounds the character count at 72 (SEC-10). */
    private static final int MAX_PASSWORD_BYTES = 72;

    private CredentialRules() {
    }

    /** Lower-cases without trimming, so surrounding spaces still fail validation. */
    static String normalise(String raw) {
        return raw == null ? null : raw.toLowerCase(Locale.ROOT);
    }

    /** Expects an already normalised value. */
    static boolean isValidUsername(String normalised) {
        return normalised != null && USERNAME.matcher(normalised).matches();
    }

    /** Expects an already normalised value. */
    static void requireValidUsername(String normalised) {
        if (!isValidUsername(normalised)) {
            throw new InvalidUsernameException();
        }
    }

    /** The password is checked exactly as submitted: never trimmed or normalised. */
    static void requireValidPassword(String raw) {
        if (raw == null
                || !fitsBcrypt(raw)
                || raw.codePointCount(0, raw.length()) < MIN_PASSWORD_CHARS
                || raw.codePoints().noneMatch(Character::isLetter)
                || raw.codePoints().noneMatch(Character::isDigit)) {
            throw new InvalidPasswordException();
        }
    }

    /** False when BCrypt would silently ignore the tail of the password. */
    static boolean fitsBcrypt(String raw) {
        return raw.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES;
    }
}
