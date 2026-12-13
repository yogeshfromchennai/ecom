package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuthPropertiesTest {

    @Test
    void sec6_to_string_never_prints_the_key_or_admin_credentials() { // REQ-001 BR-5, SEC-6
        AuthProperties properties = new AuthProperties(
                new AuthProperties.Jwt("test-signing-key-value", 3600), 10,
                new AuthProperties.Admin("test-admin-name", "test-admin-pass1"));

        assertThat(properties.toString())
                .doesNotContain("test-signing-key-value")
                .doesNotContain("test-admin-name")
                .doesNotContain("test-admin-pass1");
    }

    @Test
    void ops5_missing_groups_become_blank_values_and_default_ttl() { // REQ-001 OPS-5
        AuthProperties properties = new AuthProperties(null, 10, null);

        assertThat(properties.jwt().secret()).isEmpty();
        assertThat(properties.jwt().ttlSeconds()).isEqualTo(3600);
        assertThat(properties.admin().username()).isEmpty();
        assertThat(properties.admin().password()).isEmpty();
    }

    @Test
    void ops5_null_values_become_blank() { // REQ-001 OPS-5
        assertThat(new AuthProperties.Jwt(null, 60).secret()).isEmpty();
        assertThat(new AuthProperties.Admin(null, null)).isEqualTo(new AuthProperties.Admin("", ""));
    }

    @Test
    void ops5_environment_settings_reach_the_bound_properties() { // REQ-001 OPS-5, REL-7
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Binding.class)
                .withPropertyValues("JWT_SECRET=test-signing-key-value", "JWT_TTL_SECONDS=120", "BCRYPT_COST=11",
                        "ADMIN_USERNAME=test-admin-name", "ADMIN_PASSWORD=test-admin-pass1", "REDIS_TIMEOUT_MS=1500")
                .run(context -> {
                    assertThat(context.getBean(AuthProperties.class)).isEqualTo(new AuthProperties(
                            new AuthProperties.Jwt("test-signing-key-value", 120), 11,
                            new AuthProperties.Admin("test-admin-name", "test-admin-pass1")));
                    assertThat(context.getEnvironment().getProperty("spring.data.redis.timeout")).isEqualTo("1500ms");
                    assertThat(context.getEnvironment().getProperty("management.endpoints.web.exposure.include"))
                            .isEqualTo("health,metrics");
                });
    }

    @Test
    void ops5_unset_ttl_and_cost_bind_to_their_defaults() { // REQ-001 OPS-5
        // No application.properties here, so only the defaults declared on AuthProperties apply.
        new ApplicationContextRunner()
                .withUserConfiguration(Binding.class)
                .withPropertyValues("auth.jwt.secret=test-signing-key-value")
                .run(context -> {
                    AuthProperties properties = context.getBean(AuthProperties.class);
                    assertThat(properties.jwt().ttlSeconds()).isEqualTo(3600);
                    assertThat(properties.bcryptCost()).isEqualTo(10);
                });
    }

    // Deliberately not @Configuration, so the application's component scan never picks it up.
    @EnableConfigurationProperties(AuthProperties.class)
    static class Binding {
    }
}
