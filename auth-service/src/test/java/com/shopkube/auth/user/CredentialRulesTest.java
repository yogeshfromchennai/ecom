package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Pure unit tests for BR-1 and BR-2 (no Spring). */
class CredentialRulesTest {

    @Test
    void ac1_normalise_lower_cases_without_trimming() { // REQ-001 AC-1
        assertThat(CredentialRules.normalise("ALICE")).isEqualTo("alice");
        assertThat(CredentialRules.normalise(" Alice ")).isEqualTo(" alice ");
        assertThat(CredentialRules.normalise(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "alice", "a.b_c-d", "user123", "x-y.z_9"})
    void ac5_accepts_valid_usernames(String u) { // REQ-001 AC-5
        assertThatCode(() -> CredentialRules.requireValidUsername(u)).doesNotThrowAnyException();
    }

    static Stream<String> badUsernames() {
        return Stream.of(null, "", "  ", "ab", "a".repeat(33), "has space", "col:on", "star*", "new\nline", "café",
                "UPPER");   // requireValidUsername takes the already-normalised value
    }

    @ParameterizedTest
    @MethodSource("badUsernames")
    void ac5_rejects_invalid_usernames(String u) { // REQ-001 AC-5
        assertThatThrownBy(() -> CredentialRules.requireValidUsername(u)).isInstanceOf(InvalidUsernameException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Passw0rdX", "abcdefg1", "1234567a", "p@ss w0rd", "überSecret1"})
    void ac4_accepts_valid_passwords(String p) { // REQ-001 AC-4
        assertThatCode(() -> CredentialRules.requireValidPassword(p)).doesNotThrowAnyException();
    }

    static Stream<String> badPasswords() {
        return Stream.of(null, "", "Ab1", "abcdefg1".substring(0, 7), "abcdefgh", "12345678", "!!!!!!!!1",
                "a".repeat(72) + "1", "é".repeat(36) + "1");
    }

    @ParameterizedTest
    @MethodSource("badPasswords")
    void ac4_rejects_weak_passwords(String p) { // REQ-001 AC-4
        assertThatThrownBy(() -> CredentialRules.requireValidPassword(p)).isInstanceOf(InvalidPasswordException.class);
    }

    @Test
    void ac4_accepts_exactly_72_characters() { // REQ-001 AC-4
        assertThatCode(() -> CredentialRules.requireValidPassword("a".repeat(71) + "1")).doesNotThrowAnyException();
    }

    @Test
    void ac4_password_is_not_trimmed() { // REQ-001 AC-4
        // 7 visible characters plus a leading space is 8 characters: valid because nothing is trimmed.
        assertThatCode(() -> CredentialRules.requireValidPassword(" abcdef1")).doesNotThrowAnyException();
    }

    @Test
    void ac8_credentials_to_string_redacts_the_password() { // REQ-001 AC-8
        assertThat(new Credentials("alice", "Passw0rdX").toString()).doesNotContain("Passw0rdX");
    }
}
