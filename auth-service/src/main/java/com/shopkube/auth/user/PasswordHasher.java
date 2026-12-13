package com.shopkube.auth.user;

import com.shopkube.auth.AuthProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.UUID;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** BCrypt hashing and verification, timed as {@code auth.bcrypt} because it dominates request latency. */
@Component
public class PasswordHasher {

    private static final int MIN_COST = 10;
    private static final int MAX_COST = 12;

    private final BCryptPasswordEncoder encoder;
    private final Timer timer;
    private final String dummyHash;

    public PasswordHasher(AuthProperties properties, MeterRegistry meters) {
        int cost = properties.bcryptCost();
        if (cost < MIN_COST || cost > MAX_COST) {
            throw new IllegalStateException("BCRYPT_COST must be between " + MIN_COST + " and " + MAX_COST);
        }
        this.encoder = new BCryptPasswordEncoder(cost);
        this.timer = meters.timer("auth.bcrypt");
        // Same cost as real hashes, so a login for an unknown user takes as long as a wrong password (SEC-5).
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** The caller must have applied the password rules first: BCrypt ignores bytes beyond 72. */
    public String hash(String raw) {
        return timer.record(() -> encoder.encode(raw));
    }

    public boolean matches(String raw, String hash) {
        return timer.record(() -> encoder.matches(raw, hash));
    }

    /** One verification that can never succeed, for login paths that have no stored hash (BR-4). */
    public void matchesDummy() {
        // Calls the encoder directly so a login path counts as exactly one verification.
        timer.record(() -> encoder.matches("no-such-user", dummyHash));
    }
}
