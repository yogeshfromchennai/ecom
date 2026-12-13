package com.shopkube.auth.user;

import com.shopkube.auth.AuthProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds the configured admin once the application has started (AC-12). A rule-breaking credential propagates
 * and fails startup; an unreachable store does not (AC-14).
 */
@Component
public class AdminSeeder implements ApplicationRunner {

    private final UserService users;
    private final AuthProperties properties;

    public AdminSeeder(UserService users, AuthProperties properties) {
        this.users = users;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        users.seedAdmin(properties.admin().username(), properties.admin().password());
    }
}
