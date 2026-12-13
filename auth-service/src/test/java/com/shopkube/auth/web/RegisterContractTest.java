package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.user.Role;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RegisterContractTest extends AuthSpringTestBase {

    @Test
    void ac1_register_returns_201_with_customer_view_and_no_secret_fields() throws Exception { // REQ-001 AC-1
        register("alice", "Passw0rdX")
                .andExpect(status().isCreated())
                .andExpect(content().json("{\"username\":\"alice\",\"roles\":[\"CUSTOMER\"]}", true))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(not(containsString("assword"))))
                .andExpect(content().string(not(containsString("hash"))));
        assertThat(store.peek("alice")).isPresent();
    }

    @Test
    void ac1_register_folds_username_to_lower_case() throws Exception { // REQ-001 AC-1
        register("ALICE", "Passw0rdX")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("alice"));
        assertThat(store.peek("alice")).isPresent();
        assertThat(store.peek("ALICE")).isEmpty();
    }

    @Test
    void ac1_register_ignores_roles_in_request_body() throws Exception { // REQ-001 AC-1 (BR-3, SEC-4)
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", "mallory");
        body.put("password", "Passw0rdX");
        body.put("roles", List.of("ADMIN"));
        postJson("/auth/register", body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("CUSTOMER"));
        assertThat(store.peek("mallory").orElseThrow().roles()).containsExactly(Role.CUSTOMER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"alice", "ALICE", "Alice"})
    void ac3_duplicate_username_returns_409_and_leaves_account_unchanged(String again) throws Exception { // REQ-001 AC-3
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        String hashBefore = store.peek("alice").orElseThrow().passwordHash();

        expectError(register(again, "Different1Pw"), 409, TAKEN_ERROR);

        assertThat(store.size()).isEqualTo(1);
        assertThat(store.peek("alice").orElseThrow().passwordHash()).isEqualTo(hashBefore);
    }

    static Stream<String> weakPasswords() {
        return Stream.of(
                "Ab1xyz",                               // shorter than 8
                "abcdefgh",                             // no digit
                "12345678",                             // no letter
                "        ",                             // blanks only
                "a".repeat(72) + "1",                   // 73 chars
                "é".repeat(36) + "1");             // 37 chars but 73 UTF-8 bytes (SEC-10)
    }

    @ParameterizedTest
    @MethodSource("weakPasswords")
    void ac4_weak_password_returns_400_and_creates_no_user(String password) throws Exception { // REQ-001 AC-4
        expectError(register("alice", password), 400, PASSWORD_ERROR);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac4_missing_password_returns_400_password_message() throws Exception { // REQ-001 AC-4
        expectError(postRaw("/auth/register", "{\"username\":\"alice\"}"), 400, PASSWORD_ERROR);
        assertThat(store.isEmpty()).isTrue();
    }

    static Stream<String> boundaryPasswords() {
        return Stream.of("Abcdefg1", "a".repeat(71) + "1");   // 8 and 72 characters
    }

    @ParameterizedTest
    @MethodSource("boundaryPasswords")
    void ac4_password_at_length_boundaries_is_accepted(String password) throws Exception { // REQ-001 AC-4
        register("alice", password).andExpect(status().isCreated());
    }

    static Stream<String> invalidUsernames() {
        return Stream.of(null, "", "   ", "ab", "a".repeat(33), "bad name", "al:ce", "al*ce", "alice\n",
                "alïce", "a/b/c", "alice@example.com");
    }

    @ParameterizedTest
    @MethodSource("invalidUsernames")
    void ac5_invalid_username_returns_400_and_creates_no_user(String username) throws Exception { // REQ-001 AC-5
        expectError(register(username, "Passw0rdX"), 400, USERNAME_ERROR);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac5_missing_username_key_returns_400_username_message() throws Exception { // REQ-001 AC-5
        expectError(postRaw("/auth/register", "{\"password\":\"Passw0rdX\"}"), 400, USERNAME_ERROR);
    }

    @Test
    void ac5_username_is_checked_before_password() throws Exception { // REQ-001 AC-5
        expectError(register("a", "short"), 400, USERNAME_ERROR);
    }

    static Stream<String> boundaryUsernames() {
        return Stream.of("abc", "a".repeat(32), "a.b_c-d9");
    }

    @ParameterizedTest
    @MethodSource("boundaryUsernames")
    void ac5_username_at_boundaries_is_accepted(String username) throws Exception { // REQ-001 AC-5
        register(username, "Passw0rdX").andExpect(status().isCreated());
    }

    @Test
    void ac5_missing_body_returns_400() throws Exception { // REQ-001 AC-5
        expectError(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/auth/register").contentType("application/json")), 400, INVALID_REQUEST_ERROR);
    }

    @Test
    void ac5_malformed_json_returns_400_without_echoing_input() throws Exception { // REQ-001 AC-5 (SEC-6)
        postRaw("/auth/register", "{\"username\": \"SECRET-MARKER-xyz\", ")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"" + INVALID_REQUEST_ERROR + "\"}", true))
                .andExpect(content().string(not(containsString("SECRET-MARKER"))));
    }

    @Test
    void ac5_wrong_field_types_return_400() throws Exception { // REQ-001 AC-5
        expectError(postRaw("/auth/register", "{\"username\":123,\"password\":\"Passw0rdX\"}"), 400,
                INVALID_REQUEST_ERROR);
        expectError(postRaw("/auth/register", "{\"username\":\"alice\",\"password\":true}"), 400,
                INVALID_REQUEST_ERROR);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac5_validation_errors_do_not_echo_the_submitted_username() throws Exception { // REQ-001 AC-5 (SEC-6)
        register("bad name ECHO-CHECK", "Passw0rdX")
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("ECHO-CHECK"))));
    }
}
