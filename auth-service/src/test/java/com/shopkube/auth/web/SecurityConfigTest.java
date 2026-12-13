package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.auth.support.AuthSpringTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

class SecurityConfigTest extends AuthSpringTestBase {

    @Autowired
    private ApplicationContext context;

    @Test
    void no_default_user_exists_so_no_password_is_generated_or_logged() { // REQ-001 SEC-6
        assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
    }

    @Test
    void the_metrics_probe_is_reachable_without_a_token() throws Exception { // REQ-001 SEC-6 (OPS-5)
        mvc.perform(get("/actuator/metrics")).andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics/auth.login")).andExpect(status().isOk());
    }
}
