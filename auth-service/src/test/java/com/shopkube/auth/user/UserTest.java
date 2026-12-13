package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Pure unit tests for the User value and the byte-limit rule (no Spring). */
class UserTest {

    @Test
    void ac8_to_string_omits_hash_and_username() { // REQ-001 AC-8
        User user = Users.customer("alice");

        assertThat(user.toString()).doesNotContain(user.passwordHash()).doesNotContain("alice");
    }

    @Test
    void ac9_roles_cannot_be_changed_after_creation() { // REQ-001 AC-9
        EnumSet<Role> roles = EnumSet.of(Role.CUSTOMER);
        User user = new User("alice", "hash", roles, Instant.EPOCH);
        roles.add(Role.ADMIN);

        assertThat(user.roles()).isEqualTo(Set.of(Role.CUSTOMER));
        assertThatThrownBy(() -> user.roles().add(Role.ADMIN)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void sec10_byte_limit_counts_utf8_bytes_not_characters() { // REQ-001 SEC-10
        assertThat(CredentialRules.fitsBcrypt("é".repeat(36))).isTrue();
        assertThat(CredentialRules.fitsBcrypt("é".repeat(36) + "1")).isFalse();
    }
}
