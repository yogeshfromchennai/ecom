package com.shopkube.cart;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.cart.support.CartSpringTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Cross-user isolation through the real security chain (REQ-002 AC-5, AC-6, SEC-2): the owner is always the token
 * subject, whatever a query, body or path names. Redis is a mock, so each assertion is on the key it is given.
 */
class CartIsolationTest extends CartSpringTestBase {

    @MockBean(answer = Answers.RETURNS_DEEP_STUBS)
    private RestClient productClient;

    // AC-5
    @Test
    void readUsesOnlyTheTokenSubjectEvenWhenQueryNamesBob() throws Exception {
        when(hashOps.entries("cart:alice")).thenReturn(Map.of());

        mvc.perform(get("/cart/me").param("user", "bob").header("Authorization", bearer("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"));
        verify(hashOps).entries("cart:alice");
        verify(hashOps, never()).entries("cart:bob");
    }

    // AC-5
    @Test
    void bobsTokenReadsBobsCartNotAlices() throws Exception {
        when(hashOps.entries("cart:bob")).thenReturn(Map.of());

        mvc.perform(get("/cart/me").header("Authorization", bearer("bob")))
                .andExpect(jsonPath("$.user").value("bob"));
        verify(hashOps, never()).entries("cart:alice");
    }

    // AC-5
    @Test
    void removeAndClearTouchOnlyTheCallersKey() throws Exception {
        when(hashOps.entries(anyString())).thenReturn(Map.of());

        mvc.perform(delete("/cart/me/items/1").param("user", "bob").header("Authorization", bearer("alice")))
                .andExpect(status().isOk());
        mvc.perform(delete("/cart/me").param("user", "bob").header("Authorization", bearer("alice")))
                .andExpect(status().isOk());

        verify(hashOps).delete("cart:alice", "1");
        verify(redis).delete("cart:alice");
        verify(hashOps, never()).delete(eq("cart:bob"), any());
        verify(redis, never()).delete("cart:bob");
    }

    // AC-5: the body names bob, the product lookup succeeds; the write goes to alice's key only
    @Test
    void addWithBobNamedInBodyNeverWritesBobsKey() throws Exception {
        when(productClient.get().uri(anyString(), any(Object[].class)).retrieve().body(CartController.Product.class))
                .thenReturn(new CartController.Product(1L, "Widget", 2.5, 10, "x"));
        when(hashOps.entries("cart:alice")).thenReturn(Map.of());

        mvc.perform(post("/cart/me/items").header("Authorization", bearer("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":1,\"user\":\"bob\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"));
        verify(hashOps).increment("cart:alice", "1", 1L);
        verify(hashOps, never()).increment(eq("cart:bob"), anyString(), anyLong());
    }

    // AC-6, SEC-2: the old routes are gone with a token, for any user name
    @Test
    void oldUserRoutesAre404AndTouchNothing() throws Exception {
        String auth = bearer("alice");
        mvc.perform(get("/cart/bob").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(get("/cart/alice").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(post("/cart/bob/items").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":1}")).andExpect(status().isNotFound());
        mvc.perform(delete("/cart/bob/items/1").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(delete("/cart/bob").header("Authorization", auth)).andExpect(status().isNotFound());
        verifyNoInteractions(hashOps);
        verify(redis, never()).delete(anyString());
    }

    // AC-3, SEC-2: without a token the old routes answer 401 and nothing is read
    @Test
    void oldUserRoutesWithoutTokenAre401() throws Exception {
        mvc.perform(get("/cart/bob")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/cart/bob")).andExpect(status().isUnauthorized());
        verifyNoInteractions(hashOps);
    }
}
