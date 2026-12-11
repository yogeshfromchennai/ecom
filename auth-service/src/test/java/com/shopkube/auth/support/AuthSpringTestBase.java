package com.shopkube.auth.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.auth.AuthServiceApplication;
import com.shopkube.auth.user.InMemoryUserStore;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Shared Spring context: in-memory UserStore, mutable clock, test key, BCrypt cost 10, no admin seed.
 * Environment-style properties are used so the tests do not depend on internal property names.
 */
@SpringBootTest(classes = {AuthServiceApplication.class, AuthTestConfig.class}, properties = {
        "JWT_SECRET=" + TestKeys.SECRET,
        "BCRYPT_COST=10",
        "ADMIN_USERNAME=",
        "ADMIN_PASSWORD="
})
@AutoConfigureMockMvc
public abstract class AuthSpringTestBase {

    public static final String USERNAME_ERROR = "Username must be 3-32 characters: letters, digits, . _ -";
    public static final String PASSWORD_ERROR = "Password must be 8-72 characters and contain a letter and a digit";
    public static final String TAKEN_ERROR = "Username already taken";
    public static final String BAD_LOGIN_ERROR = "Invalid username or password";
    public static final String UNAUTHORIZED_ERROR = "Unauthorized";
    public static final String INVALID_REQUEST_ERROR = "Invalid request";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper json;
    @Autowired
    protected InMemoryUserStore store;
    @Autowired
    protected MutableClock clock;

    @BeforeEach
    void resetSharedFakes() {
        store.clear();
        clock.reset();
    }

    protected ResultActions postJson(String path, Object body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    protected ResultActions postRaw(String path, String rawBody) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(rawBody));
    }

    protected ResultActions register(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        return postJson("/auth/register", body);
    }

    protected ResultActions login(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        return postJson("/auth/login", body);
    }

    protected ResultActions me(String token) throws Exception {
        return mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token));
    }

    /** Registers (expects 201) and logs in (expects 200); returns the token. */
    protected String registerAndLogin(String username, String password) throws Exception {
        register(username, password).andExpect(status().isCreated());
        String body = login(username, password).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(body).get("token").asText();
    }

    protected static void expectError(ResultActions r, int status, String message) throws Exception {
        r.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }
}
