package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.auth.support.AuthSpringTestBase;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** NFR error and limit behaviour from api.md (413, 415, 404, 405, 503, probes). */
class HttpEdgeCasesTest extends AuthSpringTestBase {

    @Autowired
    private MeterRegistry meters;

    @ParameterizedTest
    @ValueSource(strings = {"/auth/register", "/auth/login"})
    void nfr_body_over_1_kb_returns_413(String path) throws Exception { // REQ-001 AC-4 (SEC-9)
        String big = "{\"username\":\"alice\",\"password\":\"" + "a1".repeat(1000) + "\"}";
        expectError(postRaw(path, big), 413, "Request too large");
        assertThat(store.isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/register", "/auth/login"})
    void nfr_non_json_content_type_returns_415(String path) throws Exception { // REQ-001 AC-5
        expectError(mvc.perform(post(path).contentType(MediaType.TEXT_PLAIN)
                .content("username=alice&password=Passw0rdX")), 415, "Unsupported media type");
    }

    @Test
    void nfr_unknown_path_returns_404_json() throws Exception { // REQ-001 AC-11
        expectError(mvc.perform(get("/auth/nope")), 404, "Not found");
    }

    @Test
    void nfr_wrong_method_returns_405_json() throws Exception { // REQ-001 AC-11
        expectError(mvc.perform(get("/auth/register")), 405, "Method not allowed");
    }

    @Test
    void nfr_register_returns_503_when_store_is_down() throws Exception { // REQ-001 AC-15
        store.setFailing(true);
        expectError(register("alice", "Passw0rdX"), 503, "Service unavailable");
    }

    @Test
    void nfr_login_returns_503_when_store_is_down() throws Exception { // REQ-001 AC-15
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        store.setFailing(true);
        expectError(login("alice", "Passw0rdX"), 503, "Service unavailable");
    }

    @Test
    void nfr_me_keeps_working_while_store_is_down() throws Exception { // REQ-001 AC-10
        String token = registerAndLogin("alice", "Passw0rdX");
        store.setFailing(true);
        me(token).andExpect(status().isOk())
                .andExpect(content().json("{\"username\":\"alice\",\"roles\":[\"CUSTOMER\"]}", true));
    }

    @Test
    void nfr_readiness_and_liveness_stay_up_while_store_is_down() throws Exception { // REQ-001 AC-15
        store.setFailing(true);
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/beans", "/actuator/heapdump", "/actuator/loggers"})
    void nfr_other_actuator_paths_are_not_exposed(String path) throws Exception { // REQ-001 AC-8 (SEC-6)
        int s = mvc.perform(get(path)).andReturn().getResponse().getStatus();
        assertThat(s).isIn(401, 403, 404);
    }

    @Test
    void nfr_error_bodies_never_contain_stack_traces_or_class_names() throws Exception { // REQ-001 AC-8 (SEC-6)
        postRaw("/auth/register", "{not json")
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("com.shopkube"))));
        mvc.perform(get("/auth/nope"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void nfr_register_and_login_emit_counters() throws Exception { // REQ-001 AC-2 (OPS-8)
        register("alice", "Passw0rdX").andExpect(status().isCreated());
        login("alice", "Passw0rdX").andExpect(status().isOk());
        login("alice", "WrongPassw0rd").andExpect(status().isUnauthorized());
        assertThat(meters.find("auth.register").counters()).isNotEmpty();
        assertThat(meters.find("auth.login").counters()).isNotEmpty();
        assertThat(meters.find("auth.bcrypt").timers()).isNotEmpty();
    }

    @Test
    void nfr_rejected_me_increments_counter() throws Exception { // REQ-001 AC-11 (OPS-8)
        me("not.a.jwt").andExpect(status().isUnauthorized());
        assertThat(meters.find("auth.me.rejected").counters()).isNotEmpty();
    }
}
