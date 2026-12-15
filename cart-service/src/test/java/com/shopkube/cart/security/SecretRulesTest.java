package com.shopkube.cart.security;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;

/**
 * REQ-002 AC-16, SEC-4: the signing key check refuses a missing, placeholder or weak key and never echoes it.
 *
 * <p>Surefire POJO test (public {@code test*} methods), reflection only, so it compiles before the REQ-002 security
 * dependencies and before {@code SecretRules} exist. It fails now because {@code SecretRules} is missing.
 * When a JUnit dependency is added to this module (plan task T1), annotate these methods with {@code @Test}
 * (and call {@code SecretRules} directly), or they stop running.
 */
public class SecretRulesTest {

    private static final String GOOD = "unit-test-signing-key-0123456789abcdefghijklmnop";

    // REQ-002 AC-16: a strong key is accepted
    public void testAc16_acceptsStrongKey() throws Exception {
        expect(null, problemWith("jwt.secret", GOOD));
    }

    // REQ-002 AC-16: unset (null or blank) key is refused
    public void testAc16_refusesUnsetKey() throws Exception {
        expectProblem("jwt.secret", null);
        expectProblem("jwt.secret", "");
        expectProblem("jwt.secret", "   ");
    }

    // REQ-002 AC-16: key shorter than 32 bytes is refused, message does not contain the key
    public void testAc16_refusesShortKeyWithoutEchoingIt() throws Exception {
        expectProblem("jwt.secret", "short-but-not-obvious-key-1234");
    }

    // REQ-002 AC-16: 32 bytes counted in UTF-8 bytes, not characters (31 bytes is refused, 32 is accepted)
    public void testAc16_lengthBoundaryIsThirtyTwoBytes() throws Exception {
        expectProblem("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ1");
        expect(null, problemWith("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ12"));
    }

    // REQ-002 AC-16: the placeholder and one repeated character are refused
    public void testAc16_refusesPlaceholderAndRepeatedCharacter() throws Exception {
        expectProblem("jwt.secret", "changeme");
        expectProblem("jwt.secret", "a".repeat(48));
    }

    private static void expectProblem(String setting, String value) throws Exception {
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

    private static String problemWith(String setting, String value) throws Exception {
        Class<?> type = Class.forName("com.shopkube.cart.security.SecretRules");
        Method method = type.getDeclaredMethod("problemWith", String.class, String.class);
        method.setAccessible(true);
        try {
            return (String) method.invoke(null, setting, value);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
