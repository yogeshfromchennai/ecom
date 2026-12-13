package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopkube.auth.AuthProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Pure unit tests for BCrypt hashing (no Spring). */
class PasswordHasherTest {

    private final MeterRegistry meters = new SimpleMeterRegistry();

    private PasswordHasher hasher(int cost) {
        return new PasswordHasher(new AuthProperties(null, cost, null), meters);
    }

    @Test
    void ac9_same_password_gives_different_salted_hashes_that_both_verify() { // REQ-001 AC-9
        PasswordHasher hasher = hasher(10);

        String a = hasher.hash("Passw0rdX");
        String b = hasher.hash("Passw0rdX");

        assertThat(a).startsWith("$2a$10$").hasSize(60).isNotEqualTo(b);
        assertThat(hasher.matches("Passw0rdX", a)).isTrue();
        assertThat(hasher.matches("Passw0rdX", b)).isTrue();
        assertThat(hasher.matches("Passw0rdY", a)).isFalse();
    }

    @Test
    void sec5_dummy_verification_is_one_timed_bcrypt_check() { // REQ-001 SEC-5
        PasswordHasher hasher = hasher(10);

        hasher.matchesDummy();

        assertThat(meters.get("auth.bcrypt").timer().count()).isEqualTo(1);
    }

    @Test
    void ops8_hash_and_verification_are_each_recorded_on_the_bcrypt_timer() { // REQ-001 OPS-8
        PasswordHasher hasher = hasher(10);

        String hash = hasher.hash("Passw0rdX");
        assertThat(meters.get("auth.bcrypt").timer().count()).isEqualTo(1);

        hasher.matches("Passw0rdX", hash);
        assertThat(meters.get("auth.bcrypt").timer().count()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 9, 13})
    void ac9_cost_outside_10_to_12_is_refused(int cost) { // REQ-001 AC-9
        assertThatThrownBy(() -> hasher(cost))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BCRYPT_COST");
    }
}
