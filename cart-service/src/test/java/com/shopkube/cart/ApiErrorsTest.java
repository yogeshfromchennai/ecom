package com.shopkube.cart;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.cart.support.CartSpringTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** The one JSON error shape of api.md, with a valid token (REQ-002 AC-4 neighbours, SEC-7). */
class ApiErrorsTest extends CartSpringTestBase {

    private ResultActions expectError(ResultActions result, int status, String message) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }

    // api.md: unmapped path with a token
    @Test
    void unmappedPathIs404Json() throws Exception {
        expectError(mvc.perform(get("/nothing/here").header("Authorization", bearer("alice"))), 404, "Not found");
    }

    // api.md: wrong method
    @Test
    void wrongMethodIs405Json() throws Exception {
        expectError(mvc.perform(patch("/cart/me").header("Authorization", bearer("alice"))), 405,
                "Method not allowed");
    }

    // api.md: wrong media type
    @Test
    void wrongContentTypeIs415Json() throws Exception {
        expectError(mvc.perform(post("/cart/me/items").header("Authorization", bearer("alice"))
                .contentType(MediaType.TEXT_PLAIN).content("x")), 415, "Unsupported media type");
    }

    // api.md: bad JSON, never quoting the input
    @Test
    void unreadableBodyIs400WithoutQuotingIt() throws Exception {
        expectError(mvc.perform(post("/cart/me/items").header("Authorization", bearer("alice"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":\"secret-looking-text\"}")), 400,
                "Invalid request")
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret-looking-text"))));
    }

    // REQ-002 AC-2: productId is required; a missing or null one is 400, not "unknown product"
    @Test
    void missingProductIdIs400() throws Exception {
        expectError(mvc.perform(post("/cart/me/items").header("Authorization", bearer("alice"))
                .contentType(MediaType.APPLICATION_JSON).content("{}")), 400, "Invalid request");
    }

    // REQ-002 AC-2
    @Test
    void nullProductIdIs400() throws Exception {
        expectError(mvc.perform(post("/cart/me/items").header("Authorization", bearer("alice"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":null,\"qty\":2}")), 400,
                "Invalid request");
    }

    // api.md: path id that is not a number is a type mismatch, not an ErrorResponse
    @Test
    void nonNumericProductIdIs400() throws Exception {
        expectError(mvc.perform(delete("/cart/me/items/abc").header("Authorization", bearer("alice"))), 400,
                "Invalid request");
    }

    // api.md: anything else is a bare 500 (the product service is not running in this test)
    @Test
    void unexpectedFailureIs500WithoutDetail() throws Exception {
        org.mockito.Mockito.when(hashOps.entries("cart:alice")).thenThrow(new IllegalStateException("redis-host-detail"));
        expectError(mvc.perform(get("/cart/me").header("Authorization", bearer("alice"))), 500,
                "Internal server error")
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("redis-host-detail"))));
    }
}
