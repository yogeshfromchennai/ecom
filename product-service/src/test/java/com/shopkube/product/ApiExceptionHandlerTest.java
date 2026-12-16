package com.shopkube.product;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** REQ-002 api.md: bad input and framework errors use the single error shape, with no echo of the input. */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ProductController())
                .setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private static void expectError(ResultActions r, int status, String message) throws Exception {
        r.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }

    // REQ-002 api.md: bad JSON is 400 Invalid request and the body is not quoted
    @Test
    void badJsonIsInvalidRequest() throws Exception {
        ResultActions r = mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"qty\": \"secret-text\"}"));

        expectError(r, 400, "Invalid request");
        r.andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret-text"))));
    }

    // REQ-002 api.md: a missing body is 400
    @Test
    void missingBodyIsInvalidRequest() throws Exception {
        expectError(mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON)),
                400, "Invalid request");
    }

    // REQ-002 api.md: a non-numeric product id is 400
    @Test
    void typeMismatchIsInvalidRequest() throws Exception {
        expectError(mvc.perform(get("/products/abc")), 400, "Invalid request");
    }

    // REQ-002 api.md: 405 and 415 keep their status
    @Test
    void methodAndMediaTypeErrors() throws Exception {
        expectError(mvc.perform(post("/products")), 405, "Method not allowed");
        expectError(mvc.perform(post("/products/1/reserve").contentType(MediaType.TEXT_PLAIN).content("x")),
                415, "Unsupported media type");
    }
}
