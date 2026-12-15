package com.shopkube.order.security;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.order.OrderServiceApplication;
import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.OrderTestConfig;
import com.shopkube.order.support.TestKeys;
import com.shopkube.order.support.TestTokens;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Real security chain and decoder, test key and fixed clock; tokens are real, not post-processors. */
@SpringBootTest(classes = {OrderServiceApplication.class, OrderTestConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN})
@AutoConfigureMockMvc
abstract class SecuritySpringTestBase {

    @Autowired
    protected MockMvc mvc;

    protected static String bearer(String sub, String... roles) {
        return "Bearer " + TestTokens.valid(MutableClock.START, sub, List.of(roles));
    }

    protected static void expectError(ResultActions result, int status, String message) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }
}
