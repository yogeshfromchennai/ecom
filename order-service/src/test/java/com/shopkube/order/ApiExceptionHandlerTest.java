package com.shopkube.order;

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
import org.springframework.web.client.RestClient;

/** REQ-002 api.md, SEC-7: framework and unexpected errors use the single error shape, with no detail. */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // Port 1 refuses connections: a downstream failure is an unexpected error here.
        RestClient down = RestClient.builder().baseUrl("http://localhost:1").build();
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(down, down))
                .setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private static void expectError(ResultActions r, int status, String message) throws Exception {
        r.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }

    // REQ-002 api.md: wrong method is 405
    @Test
    void methodNotAllowed() throws Exception {
        expectError(mvc.perform(post("/orders/alice")), 405, "Method not allowed");
    }

    // REQ-002 api.md: an unmapped path is 404
    @Test
    void notFound() throws Exception {
        expectError(mvc.perform(get("/nothing/here")), 404, "Not found");
    }

    // REQ-002 SEC-7: an unexpected error is a 500 whose body names neither host nor exception
    @Test
    void unexpectedErrorIsGeneric() throws Exception {
        ResultActions r = mvc.perform(post("/orders/alice/checkout"));

        expectError(r, 500, "Internal server error");
        r.andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("localhost"))));
    }
}
