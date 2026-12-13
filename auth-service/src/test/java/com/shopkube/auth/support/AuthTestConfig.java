package com.shopkube.auth.support;

import com.shopkube.auth.user.InMemoryUserStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the Redis store and the system clock with fakes (lld.md seams). */
@TestConfiguration
public class AuthTestConfig {

    @Bean
    @Primary
    public InMemoryUserStore inMemoryUserStore() {
        return new InMemoryUserStore();
    }

    @Bean
    @Primary
    public MutableClock testClock() {
        return new MutableClock();
    }
}
