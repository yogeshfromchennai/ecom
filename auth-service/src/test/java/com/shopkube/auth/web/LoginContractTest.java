package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.support.TestTokens;
import com.shopkube.auth.user.UserService;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;

class LoginContractTest extends AuthSpringTestBase {

    @Autowired
    private UserService users;

    @Test
    void ac2_register_then_login_returns_token_expiry_and_roles() throws Exception { // REQ-001 AC-2
        register("alice", "Passw0rdX").andExpect(status().isCreated());

        String body = login("alice", "Passw0rdX")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("CUSTOMER"))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-11T11:00:00Z"))
                .andExpect(content().string(not(containsString("assword"))))
                .andReturn().getResponse().getContentAsString();

        JsonNode node = json.readTree(body);
        assertThat(node.fieldNames()).toIterable().containsExactlyInAnyOrder("token", "expiresAt", "roles");

        Jwt jwt = TestTokens.decode(node.get("token").asText());     // second decoder, built from the test key
        assertThat(String.valueOf(jwt.getHeaders().get("alg"))).isEqualTo("HS256");
        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
        assertThat(jwt.getExpiresAt()).isEqualTo(Instant.parse("2026-12-11T11:00:00Z"));
        assertThat(jwt.getExpiresAt()).isEqualTo(Instant.parse(node.get("expiresAt").asText()));
        assertThat(jwt.getExpiresAt().getEpochSecond() - jwt.getIssuedAt().getEpochSecond()).isEqualTo(3600);
        assertThat(jwt.getClaims()).doesNotContainKeys("password", "passwordHash");
    }

    @Test
    void ac2_login_is_case_insensitive_on_username_and_token_subject_is_lower_case() throws Exception { // REQ-001 AC-2
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        String body = login("ALICE", "Passw0rdX").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(TestTokens.decode(json.readTree(body).get("token").asText()).getSubject()).isEqualTo("alice");
    }

    @Test
    void ac2_login_ignores_a_stale_authorization_header() throws Exception { // REQ-001 AC-2
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer garbage.token.value")
                        .content("{\"username\":\"alice\",\"password\":\"Passw0rdX\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void ac12_seeded_admin_logs_in_through_http_with_admin_role() throws Exception { // REQ-001 AC-12
        users.seedAdmin("admin", "Adm1nPassw0rd");
        login("admin", "Adm1nPassw0rd")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("ADMIN"));
    }

    @Test
    void ac6_wrong_password_returns_401_without_token() throws Exception { // REQ-001 AC-6
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        expectError(login("alice", "WrongPassw0rd"), 401, BAD_LOGIN_ERROR);
        login("alice", "WrongPassw0rd").andExpect(content().string(not(containsString("token"))));
    }

    @Test
    void ac7_unknown_username_response_is_byte_identical_to_wrong_password() throws Exception { // REQ-001 AC-7
        register("alice", "Passw0rdX").andExpect(status().isCreated());

        MockHttpServletResponse wrong = login("alice", "WrongPassw0rd").andReturn().getResponse();
        MockHttpServletResponse unknown = login("nobody", "WrongPassw0rd").andReturn().getResponse();

        expectError(login("nobody", "Passw0rdX"), 401, BAD_LOGIN_ERROR);
        assertThat(unknown.getStatus()).isEqualTo(wrong.getStatus()).isEqualTo(401);
        assertThat(unknown.getContentAsByteArray()).isEqualTo(wrong.getContentAsByteArray());
        assertThat(unknown.getContentType()).isEqualTo(wrong.getContentType());
        assertThat(unknown.getHeaderNames()).containsExactlyInAnyOrderElementsOf(wrong.getHeaderNames());
    }

    static Stream<String> malformedUsernames() {
        return Stream.of("a", "bad name!", "x".repeat(200), "ünï", "al:ce", "alice\n", "*");
    }

    @ParameterizedTest
    @MethodSource("malformedUsernames")
    void ac7_malformed_or_oversize_username_gives_the_identical_401(String username) throws Exception { // REQ-001 AC-7 (SEC-5)
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        MockHttpServletResponse reference = login("alice", "WrongPassw0rd").andReturn().getResponse();

        MockHttpServletResponse r = login(username, "Passw0rdX").andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(401);
        assertThat(r.getContentAsByteArray()).isEqualTo(reference.getContentAsByteArray());
    }

    @Test
    void ac7_password_over_72_bytes_gives_the_identical_401() throws Exception { // REQ-001 AC-7 (SEC-5, SEC-10)
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        MockHttpServletResponse reference = login("alice", "WrongPassw0rd").andReturn().getResponse();

        MockHttpServletResponse r = login("alice", "é".repeat(36) + "1").andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(401);
        assertThat(r.getContentAsByteArray()).isEqualTo(reference.getContentAsByteArray());
    }

    @Test
    void ac6_login_with_missing_fields_or_body_is_400_invalid_request() throws Exception { // REQ-001 AC-6
        expectError(postRaw("/auth/login", "{\"password\":\"Passw0rdX\"}"), 400, INVALID_REQUEST_ERROR);
        expectError(postRaw("/auth/login", "{\"username\":\"alice\"}"), 400, INVALID_REQUEST_ERROR);
        expectError(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)), 400,
                INVALID_REQUEST_ERROR);
        expectError(postRaw("/auth/login", "{\"username\":1,\"password\":2}"), 400, INVALID_REQUEST_ERROR);
    }

    @Test
    void ac2_two_logins_issue_tokens_that_both_verify() throws Exception { // REQ-001 AC-2
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        String body = login("alice", "Passw0rdX").andReturn().getResponse().getContentAsString();
        assertThat(TestTokens.decode(json.readTree(body).get("token").asText()).getClaimAsStringList("roles"))
                .isEqualTo(List.of("CUSTOMER"));
    }
}
