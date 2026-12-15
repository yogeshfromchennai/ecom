package com.shopkube.product.support;

/** Test-only values. Never real secrets. */
public final class TestKeys {

    /** 48 bytes, not a placeholder. */
    public static final String SECRET = "unit-test-signing-key-0123456789abcdefghijklmnop";
    public static final String OTHER_SECRET = "another-test-signing-key-ZYXWVUTSRQPONMLKJIHGFEDCBA";

    private TestKeys() {
    }
}
