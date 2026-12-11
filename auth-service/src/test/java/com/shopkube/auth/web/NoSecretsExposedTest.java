package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.support.LogCapture;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** AC-8 / BR-5: no response body, log line or token contains the plaintext password or the hash. */
class NoSecretsExposedTest extends AuthSpringTestBase {

    private static final String USER = "zebra.user77";
    private static final String PASSWORD = "Sup3rSecretPw";
    private static final String WRONG = "Wr0ngSecretPw99";

    @Test
    void ac8_register_login_and_failed_login_never_expose_password_hash_or_token() throws Exception { // REQ-001 AC-8
        List<String> bodies = new ArrayList<>();
        String token;
        String hash;
        try (LogCapture capture = new LogCapture()) {
            bodies.add(register(USER, PASSWORD).andExpect(status().isCreated()).andReturn().getResponse()
                    .getContentAsString());
            String loginBody = login(USER, PASSWORD).andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsString();
            bodies.add(loginBody);
            token = json.readTree(loginBody).get("token").asText();
            bodies.add(login(USER, WRONG).andExpect(status().isUnauthorized()).andReturn().getResponse()
                    .getContentAsString());
            bodies.add(login("nobody.here", WRONG).andExpect(status().isUnauthorized()).andReturn().getResponse()
                    .getContentAsString());
            bodies.add(me(token).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            bodies.add(register(USER, PASSWORD).andExpect(status().isConflict()).andReturn().getResponse()
                    .getContentAsString());
            bodies.add(register("zz", "weak").andExpect(status().isBadRequest()).andReturn().getResponse()
                    .getContentAsString());
            hash = store.peek(USER).orElseThrow().passwordHash();
            String allLogs = LogCapture.text(capture.events());

            assertThat(allLogs).doesNotContain(PASSWORD).doesNotContain(WRONG).doesNotContain(hash)
                    .doesNotContain(token).doesNotContain("Bearer ");
            String payload = token.split("\\.")[1];
            assertThat(allLogs).doesNotContain(payload);
        }

        for (String body : bodies) {
            assertThat(body).doesNotContain(PASSWORD).doesNotContain(WRONG).doesNotContain(hash)
                    .doesNotContain("passwordHash").doesNotContain("$2a$").doesNotContain("$2b$");
        }
        assertThat(token.split("\\.")[1]).isNotBlank();
        // The token payload carries only sub, roles, iat, exp.
        assertThat(new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1])))
                .doesNotContain(PASSWORD).doesNotContain(hash);
    }

    @Test
    void ac8_audit_lines_do_not_contain_the_plain_username() throws Exception { // REQ-001 AC-8 (spec section 6, SEC-8)
        try (LogCapture capture = new LogCapture()) {
            register(USER, PASSWORD).andExpect(status().isCreated());
            login(USER, PASSWORD).andExpect(status().isOk());
            login(USER, WRONG).andExpect(status().isUnauthorized());

            assertThat(capture.appEvents()).as("audit events are emitted for register and login").isNotEmpty();
            assertThat(LogCapture.text(capture.appEvents())).doesNotContain(USER);
        }
    }

    @Test
    void ac8_signing_key_and_authorization_header_are_never_logged() throws Exception { // REQ-001 AC-8
        try (LogCapture capture = new LogCapture()) {
            String token = registerAndLogin(USER, PASSWORD);
            me(token).andExpect(status().isOk());
            me("bad.token.here").andExpect(status().isUnauthorized());
            String all = LogCapture.text(capture.events());
            assertThat(all).doesNotContain(com.shopkube.auth.support.TestKeys.SECRET).doesNotContain("bad.token.here");
        }
    }
}
