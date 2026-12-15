package com.shopkube.cart.security;

import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * REQ-002 AC-16, SEC-4: the signing key check refuses a missing, placeholder or weak key and never echoes it.
 *
 * <p>Written as a Surefire POJO test before the module had JUnit; now that spring-boot-starter-test is a
 * dependency (plan T1) the methods carry {@code @Test} and call {@code SecretRules} directly. Assertions unchanged.
 */
public class SecretRulesTest {

    private static final String GOOD = "unit-test-signing-key-0123456789abcdefghijklmnop";

    // REQ-002 AC-16: a strong key is accepted
    @Test
    public void testAc16_acceptsStrongKey() {
        expect(null, problemWith("jwt.secret", GOOD));
    }

    // REQ-002 AC-16: unset (null or blank) key is refused
    @Test
    public void testAc16_refusesUnsetKey() {
        expectProblem("jwt.secret", null);
        expectProblem("jwt.secret", "");
        expectProblem("jwt.secret", "   ");
    }

    // REQ-002 AC-16: key shorter than 32 bytes is refused, message does not contain the key
    @Test
    public void testAc16_refusesShortKeyWithoutEchoingIt() {
        expectProblem("jwt.secret", "short-but-not-obvious-key-1234");
    }

    // REQ-002 AC-16: 32 bytes counted in UTF-8 bytes, not characters (31 bytes is refused, 32 is accepted)
    @Test
    public void testAc16_lengthBoundaryIsThirtyTwoBytes() {
        expectProblem("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ1");
        expect(null, problemWith("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ12"));
    }

    // REQ-002 AC-16: the placeholder and one repeated character are refused
    @Test
    public void testAc16_refusesPlaceholderAndRepeatedCharacter() {
        expectProblem("jwt.secret", "changeme");
        expectProblem("jwt.secret", "a".repeat(48));
    }

    // REQ-002 AC-16: multi-byte characters count by bytes: 16 two-byte characters are exactly 32 bytes
    @Test
    public void testAc16_countsMultiByteCharactersAsBytes() {
        expect(null, problemWith("jwt.secret", "éè".repeat(8)));
        expectProblem("jwt.secret", "éè".repeat(7) + "é");
    }

    private static void expectProblem(String setting, String value) {
        String message = problemWith(setting, value);
        if (message == null || message.isBlank()) {
            throw new AssertionError("expected a problem for <" + value + "> but got none");
        }
        if (!message.contains(setting)) {
            throw new AssertionError("message must name the setting " + setting + ": " + message);
        }
        if (value != null && !value.isBlank() && message.contains(value)) {
            throw new AssertionError("message must not contain the value: " + message);
        }
    }

    private static String problemWith(String setting, String value) {
        return SecretRules.problemWith(setting, value);
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
