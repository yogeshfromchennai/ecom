package com.shopkube.product.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.product.ProductServiceApplication;
import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.ProductTestConfig;
import com.shopkube.product.support.TestKeys;
import com.shopkube.product.support.TestTokens;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Real security chain and decoder, test key and fixed clock; tokens are real, not post-processors. */
@SpringBootTest(classes = {ProductServiceApplication.class, ProductTestConfig.class},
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

    /** Stock of product 1 is unchanged (25), so a refused reserve changed nothing. */
    protected void expectStockUntouched() throws Exception {
        mvc.perform(get("/products/1")).andExpect(jsonPath("$.stock").value(25));
    }
}
