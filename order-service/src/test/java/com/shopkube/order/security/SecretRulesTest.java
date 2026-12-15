package com.shopkube.order.security;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * REQ-002 AC-16, SEC-4: the signing key and the service credential checks refuse missing or weak values and never
 * echo them.
 *
 * <p>Reflection only, so it compiles before {@code SecretRules} exists. The class is disabled until then; the task
 * that creates {@code SecretRules} must remove {@code @Disabled} (and may call it directly).
 */
@Disabled("REQ-002 AC-16/SEC-4: enable when SecretRules exists (task that creates it must remove this)")
public class SecretRulesTest {

    private static final String KEY = "unit-test-signing-key-0123456789abcdefghijklmnop";
    private static final String SERVICE = "service-credential-ZYXWVUTSRQPONMLKJIHGFEDCBA-01";

    // REQ-002 AC-16: a strong key is accepted
    @Test
    public void testAc16_acceptsStrongKey() throws Exception {
        expect(null, problemWith("jwt.secret", KEY));
    }

    // REQ-002 AC-16: unset key, short key, placeholder and repeated character are refused, value not echoed
    @Test
    public void testAc16_refusesWeakKeys() throws Exception {
        expectProblem(problemWith("jwt.secret", null), "jwt.secret", null);
        expectProblem(problemWith("jwt.secret", ""), "jwt.secret", "");
        expectProblem(problemWith("jwt.secret", "short-but-not-obvious-key-1234"), "jwt.secret",
                "short-but-not-obvious-key-1234");
        expectProblem(problemWith("jwt.secret", "changeme"), "jwt.secret", "changeme");
        expectProblem(problemWith("jwt.secret", "a".repeat(48)), "jwt.secret", "a".repeat(48));
    }

    // REQ-002 AC-16: 32 bytes is the boundary
    @Test
    public void testAc16_lengthBoundaryIsThirtyTwoBytes() throws Exception {
        expectProblem(problemWith("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ1"), "jwt.secret",
                "abcdefghij0123456789ABCDEFGHIJ1");
        expect(null, problemWith("jwt.secret", "abcdefghij0123456789ABCDEFGHIJ12"));
    }

    // REQ-002 AC-16, SEC-4: a strong service credential that differs from the key is accepted
    @Test
    public void testSec4_acceptsStrongServiceToken() throws Exception {
        expect(null, serviceTokenProblem(SERVICE, KEY));
    }

    // REQ-002 SEC-4: weak service credentials are refused and not echoed
    @Test
    public void testSec4_refusesWeakServiceTokens() throws Exception {
        for (String weak : new String[] {null, "", "  ", "changeme", "b".repeat(48), "too-short-credential-12345"}) {
            expectProblem(serviceTokenProblem(weak, KEY), null, weak);
        }
    }

    // REQ-002 SEC-4: a service credential with a space, or non-ASCII characters, is refused
    @Test
    public void testSec4_refusesNonVisibleAsciiServiceToken() throws Exception {
        String withSpace = "service credential ZYXWVUTSRQPONMLKJIHGFEDCBA-01";
        String nonAscii = "service-credential-éè-ZYXWVUTSRQPONMLKJIHGFEDCBA";
        expectProblem(serviceTokenProblem(withSpace, KEY), null, withSpace);
        expectProblem(serviceTokenProblem(nonAscii, KEY), null, nonAscii);
    }

    // REQ-002 SEC-4: a service credential equal to the signing key is refused
    @Test
    public void testSec4_refusesServiceTokenEqualToKey() throws Exception {
        expectProblem(serviceTokenProblem(KEY, KEY), null, KEY);
    }

    private static void expectProblem(String message, String setting, String value) {
        if (message == null || message.isBlank()) {
            throw new AssertionError("expected a problem for <" + value + "> but got none");
        }
        if (setting != null && !message.contains(setting)) {
            throw new AssertionError("message must name the setting " + setting + ": " + message);
        }
        if (value != null && !value.isBlank() && message.contains(value)) {
            throw new AssertionError("message must not contain the value: " + message);
        }
    }

    private static String problemWith(String setting, String value) throws Exception {
        return call("problemWith", new Class<?>[] {String.class, String.class}, setting, value);
    }

    private static String serviceTokenProblem(String token, String jwtSecret) throws Exception {
        return call("serviceTokenProblem", new Class<?>[] {String.class, String.class}, token, jwtSecret);
    }

    private static String call(String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = Class.forName("com.shopkube.order.security.SecretRules");
        Method method = type.getDeclaredMethod(name, types);
        method.setAccessible(true);
        try {
            return (String) method.invoke(null, args);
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
