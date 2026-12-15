package com.shopkube.cart;

import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * Characterization of cart-service Redis connection settings from application.properties (REQ-001 OPS-4, REL-6).
 *
 * <p>JUnit 5 runs these methods through {@code @Test} (REQ-002 T1 added spring-boot-starter-test).
 */
public class RedisPasswordConfigTest {

    // REQ-001 OPS-4: existing behaviour, host defaults to localhost and port is 6379
    @Test
    public void testDefaultsKeepHostAndPort() {
        withRedis(Map.of(), redis -> {
            expect("localhost", redis.getHostName());
            expect(6379, redis.getPort());
        });
    }

    // REQ-001 OPS-4: existing behaviour, host comes from REDIS_HOST
    @Test
    public void testHostComesFromRedisHost() {
        withRedis(Map.of("REDIS_HOST", "redis"), redis -> expect("redis", redis.getHostName()));
    }

    // REQ-001 OPS-4: unset or empty REDIS_PASSWORD means no auth, as before
    @Test
    public void testNoPasswordWhenRedisPasswordUnsetOrEmpty() {
        withRedis(Map.of(), redis -> expect("", Objects.toString(redis.getPassword(), "")));
        withRedis(Map.of("REDIS_PASSWORD", ""), redis -> expect("", Objects.toString(redis.getPassword(), "")));
    }

    // REQ-001 OPS-4, REL-6: REDIS_PASSWORD is used as the Redis password
    @Test
    public void testPasswordComesFromRedisPassword() {
        withRedis(Map.of("REDIS_PASSWORD", "test-only-value"),
                redis -> expect("test-only-value", redis.getPassword()));
    }

    private interface Check {
        void on(LettuceConnectionFactory redis);
    }

    /** Loads application.properties with only the given variables, ignoring the machine's environment. */
    private static void withRedis(Map<String, Object> variables, Check check) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("test", variables));
        ConfigDataEnvironmentPostProcessor.applyTo(environment);

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(environment);
            context.register(RedisAutoConfiguration.class);
            context.refresh();
            check.on(context.getBean(LettuceConnectionFactory.class));
        }
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
