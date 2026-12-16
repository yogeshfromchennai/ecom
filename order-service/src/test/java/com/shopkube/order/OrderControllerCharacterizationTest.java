package com.shopkube.order;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shopkube.order.audit.AuditLog;
import com.shopkube.order.security.ServiceCredentialConfig;
import com.shopkube.order.support.TestKeys;
import java.time.Clock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

/**
 * Characterization of the current (pre-REQ-002) checkout and list behaviour. Downstream cart-service and
 * product-service are stubbed with MockRestServiceServer; no network.
 */
class OrderControllerCharacterizationTest {

    private static final String CART = "http://cart.test";
    private static final String PRODUCTS = "http://products.test";
    private static final String CART_JSON = """
            {"user":"alice","items":[
              {"productId":1,"name":"Pen","emoji":"x","price":2.5,"qty":2,"lineTotal":5.0},
              {"productId":2,"name":"Ink","emoji":"y","price":4.0,"qty":1,"lineTotal":4.0}],
             "total":9.0}""";

    private static final String AUTH = "Bearer test-token";

    private MockRestServiceServer cartServer;
    private MockRestServiceServer productServer;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        RestClient.Builder cartBuilder = RestClient.builder().baseUrl(CART);
        RestClient.Builder productBuilder = RestClient.builder().baseUrl(PRODUCTS);
        cartServer = MockRestServiceServer.bindTo(cartBuilder).build();
        productServer = MockRestServiceServer.bindTo(productBuilder).build();
        ServiceCredentialConfig credential = new ServiceCredentialConfig(TestKeys.SERVICE_TOKEN, TestKeys.SECRET,
                new AuditLog(Clock.systemUTC()));
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(new CartClient(cartBuilder.build()),
                new ReservationClient(productBuilder.build(), credential))).build();
    }

    // the cart is now read for the token's owner: GET /cart/me
    private void stubCart(String user, String json) {
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", AUTH))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    // AC-7
    @Test
    void checkoutReservesStockCreatesOrderAndClearsCart() throws Exception {
        stubCart("alice", CART_JSON);
        productServer.expect(requestTo(PRODUCTS + "/products/1/reserve")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"qty\":2}")).andRespond(withSuccess());
        productServer.expect(requestTo(PRODUCTS + "/products/2/reserve")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"qty\":1}")).andRespond(withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", AUTH)).andRespond(withSuccess());

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(1001))
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.total").value(9.0))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.servedBy").isNotEmpty());

        cartServer.verify();
        productServer.verify();
    }

    // AC-9
    @Test
    void checkoutOfEmptyCartIsBadRequestAndReservesNothing() throws Exception {
        stubCart("bob", "{\"user\":\"bob\",\"items\":[],\"total\":0.0}");

        mvc.perform(post("/orders/bob/checkout").header("Authorization", AUTH)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("cart is empty"));

        cartServer.verify();
        productServer.verify();
    }

    // AC-10
    @Test
    void checkoutPassesThroughReservationClientErrorAndKeepsCart() throws Exception {
        stubCart("alice", CART_JSON);
        // the cart must not be cleared: any DELETE of the cart fails the request and the test
        cartServer.expect(never(), requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE));
        productServer.expect(requestTo(PRODUCTS + "/products/1/reserve"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"insufficient stock\"}"));

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("insufficient stock"));

        mvc.perform(get("/orders/alice")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        cartServer.verify();
        productServer.verify();
    }

    // AC-8
    @Test
    void listReturnsOnlyThatUsersOrdersNewestFirst() throws Exception {
        for (int i = 0; i < 2; i++) {
            checkoutAlice();
        }

        mvc.perform(get("/orders/alice")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].orderId").value(1002))
                .andExpect(jsonPath("$[1].orderId").value(1001));
        mvc.perform(get("/orders/carol")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    private void checkoutAlice() throws Exception {
        cartServer.reset();
        productServer.reset();
        stubCart("alice", CART_JSON);
        productServer.expect(requestTo(PRODUCTS + "/products/1/reserve")).andRespond(withSuccess());
        productServer.expect(requestTo(PRODUCTS + "/products/2/reserve")).andRespond(withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withSuccess());
        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH)).andExpect(status().isCreated());
    }
}
