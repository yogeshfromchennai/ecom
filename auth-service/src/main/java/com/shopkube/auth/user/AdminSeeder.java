package com.shopkube.auth.user;

import com.shopkube.auth.AuthProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Seeds the configured admin once the application has started (AC-12). A rule-breaking credential propagates
 * and fails startup; an unreachable store does not (AC-14). The seed is then retried until the store answers, so
 * that the admin exists without a restart. Retrying is safe: the seed only ever creates a missing account.
 */
@Component
public class AdminSeeder implements ApplicationRunner {

    private final UserService users;
    private final AuthProperties properties;
    /** Set by the startup thread and read by the scheduler's. */
    private volatile boolean pending;

    public AdminSeeder(UserService users, AuthProperties properties) {
        this.users = users;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    /** Does nothing unless the last attempt found the store unavailable. */
    @Scheduled(fixedDelayString = "${auth.admin.seed-retry-ms:10000}")
    void retryPendingSeed() {
        if (pending) {
            seed();
        }
    }

    private void seed() {
        SeedOutcome outcome = users.seedAdmin(properties.admin().username(), properties.admin().password());
        pending = outcome == SeedOutcome.UNAVAILABLE;
    }
}
