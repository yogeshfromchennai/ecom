package com.shopkube.product.support;

/** Test-only values. Never real secrets. */
public final class TestKeys {

    /** 48 bytes, not a placeholder. */
    public static final String SECRET = "unit-test-signing-key-0123456789abcdefghijklmnop";
    public static final String OTHER_SECRET = "another-test-signing-key-ZYXWVUTSRQPONMLKJIHGFEDCBA";

    /** The reserve credential the tests configure; differs from both keys. */
    public static final String SERVICE_TOKEN = "service-credential-ZYXWVUTSRQPONMLKJIHGFEDCBA-01";

    private TestKeys() {
    }
}
