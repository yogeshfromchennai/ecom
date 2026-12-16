package com.shopkube.cart;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

/**
 * The cart routes' bodies, first characterized on the {user} routes (REQ-002 T1), now on /cart/me with the same
 * bodies (AC-1, AC-2, BR-5). The caller is the token subject "alice"; the Jwt is resolved from the security context.
 */
class CartUserRoutesCharacterizationTest {

    private static final String PRODUCTS = "http://products.test";
    private static final String P1 = "{\"id\":1,\"name\":\"Mug\",\"price\":2.5,\"stock\":9,\"emoji\":\"M\"}";
    private static final String P2 = "{\"id\":2,\"name\":\"Hat\",\"price\":10.0,\"stock\":3,\"emoji\":\"H\"}";

    private final Map<Object, Object> hash = new LinkedHashMap<>();
    private StringRedisTemplate redis;
    private HashOperations<String, Object, Object> hashOps;
    private MockRestServiceServer products;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        hashOps = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn((HashOperations) hashOps);
        when(hashOps.entries("cart:alice")).thenAnswer(i -> Map.copyOf(hash));
        when(hashOps.increment(eq("cart:alice"), any(), eq(2L))).thenAnswer(i -> {
            hash.merge(i.getArgument(1), "2", (a, b) -> String.valueOf(Integer.parseInt(a.toString()) + 2));
            return 2L;
        });
        when(hashOps.increment(eq("cart:alice"), any(), eq(1L))).thenAnswer(i -> {
            hash.merge(i.getArgument(1), "1", (a, b) -> String.valueOf(Integer.parseInt(a.toString()) + 1));
            return 1L;
        });
        when(hashOps.delete(eq("cart:alice"), any(Object[].class))).thenAnswer(i -> {
            hash.remove(i.getArgument(1));
            return 1L;
        });

        RestClient.Builder builder = RestClient.builder().baseUrl(PRODUCTS);
        products = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject("alice").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        mvc = MockMvcBuilders.standaloneSetup(new CartController(redis, builder.build()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getEmptyCartReturnsUserEmptyItemsAndZeroTotal() throws Exception {
        mvc.perform(get("/cart/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(0.0));
    }

    @Test
    void getCartPricesLinesFromProductServiceSortedByProductId() throws Exception {
        hash.put("2", "2");
        hash.put("1", "3");
        products.expect(requestTo(PRODUCTS + "/products/1")).andRespond(withSuccess(P1, MediaType.APPLICATION_JSON));
        products.expect(requestTo(PRODUCTS + "/products/2")).andRespond(withSuccess(P2, MediaType.APPLICATION_JSON));

        mvc.perform(get("/cart/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Mug"))
                .andExpect(jsonPath("$.items[0].emoji").value("M"))
                .andExpect(jsonPath("$.items[0].price").value(2.5))
                .andExpect(jsonPath("$.items[0].qty").value(3))
                .andExpect(jsonPath("$.items[0].lineTotal").value(7.5))
                .andExpect(jsonPath("$.items[1].productId").value(2))
                .andExpect(jsonPath("$.items[1].qty").value(2))
                .andExpect(jsonPath("$.items[1].lineTotal").value(20.0))
                .andExpect(jsonPath("$.total").value(27.5));
    }

    @Test
    void postItemDefaultsQtyToOneAndReturnsCart() throws Exception {
        products.expect(requestTo(PRODUCTS + "/products/1")).andRespond(withSuccess(P1, MediaType.APPLICATION_JSON));
        products.expect(requestTo(PRODUCTS + "/products/1")).andRespond(withSuccess(P1, MediaType.APPLICATION_JSON));

        mvc.perform(post("/cart/me/items").contentType(MediaType.APPLICATION_JSON).content("{\"productId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].qty").value(1))
                .andExpect(jsonPath("$.total").value(2.5));
        verify(hashOps).increment("cart:alice", "1", 1L);
    }

    @Test
    void postItemWithQtyAddsThatQuantity() throws Exception {
        products.expect(requestTo(PRODUCTS + "/products/2")).andRespond(withSuccess(P2, MediaType.APPLICATION_JSON));
        products.expect(requestTo(PRODUCTS + "/products/2")).andRespond(withSuccess(P2, MediaType.APPLICATION_JSON));

        mvc.perform(post("/cart/me/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":2,\"qty\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].qty").value(2))
                .andExpect(jsonPath("$.items[0].lineTotal").value(20.0))
                .andExpect(jsonPath("$.total").value(20.0));
    }

    @Test
    void postUnknownProductReturns404WithErrorAndLeavesCartUntouched() throws Exception {
        products.expect(requestTo(PRODUCTS + "/products/99")).andRespond(withResourceNotFound());

        mvc.perform(post("/cart/me/items").contentType(MediaType.APPLICATION_JSON).content("{\"productId\":99}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("unknown product"));
        verify(hashOps, never()).increment(any(), any(), eq(1L));
        products.verify();
    }

    @Test
    void deleteItemRemovesLineAndReturnsCart() throws Exception {
        hash.put("1", "3");
        hash.put("2", "2");
        products.expect(requestTo(PRODUCTS + "/products/2")).andRespond(withSuccess(P2, MediaType.APPLICATION_JSON));

        mvc.perform(delete("/cart/me/items/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(2))
                .andExpect(jsonPath("$.total").value(20.0));
        verify(hashOps).delete("cart:alice", "1");
    }

    @Test
    void deleteCartClearsKeyAndReturnsClearedTrue() throws Exception {
        mvc.perform(delete("/cart/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cleared").value(true));
        verify(redis).delete("cart:alice");
    }
}
