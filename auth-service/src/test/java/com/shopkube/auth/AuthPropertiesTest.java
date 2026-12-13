package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AuthPropertiesTest {

    @Test
    void sec2_to_string_never_prints_the_key_or_admin_credentials() { // REQ-001 SEC-2
        AuthProperties properties = new AuthProperties(
                new AuthProperties.Jwt("test-signing-key-value", 3600), 10,
                new AuthProperties.Admin("test-admin-name", "test-admin-pass1"));

        assertThat(properties.toString())
                .doesNotContain("test-signing-key-value")
                .doesNotContain("test-admin-name")
                .doesNotContain("test-admin-pass1");
    }

    @Test
    void ac13_missing_groups_bind_to_blank_values_and_default_ttl() { // REQ-001 AC-13
        AuthProperties properties = new AuthProperties(null, 10, null);

        assertThat(properties.jwt().secret()).isEmpty();
        assertThat(properties.jwt().ttlSeconds()).isEqualTo(3600);
        assertThat(properties.admin().username()).isEmpty();
        assertThat(properties.admin().password()).isEmpty();
    }

    @Test
    void ac14_null_values_become_blank() { // REQ-001 AC-14
        assertThat(new AuthProperties.Jwt(null, 60).secret()).isEmpty();
        assertThat(new AuthProperties.Admin(null, null)).isEqualTo(new AuthProperties.Admin("", ""));
    }
}
