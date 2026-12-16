package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.order.audit.AuditLog;
import com.shopkube.order.security.ServiceCredentialConfig;
import com.shopkube.order.support.LogCapture;
import com.shopkube.order.support.TestKeys;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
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
                new ReservationClient(productBuilder.build(), credential), new AuditLog(Clock.systemUTC()))).build();
    }

    private void expectReserve(int productId, ResponseCreator response) {
        productServer.expect(requestTo(PRODUCTS + "/products/" + productId + "/reserve")).andRespond(response);
    }

    private void assertNoOrderRecorded() throws Exception {
        mvc.perform(get("/orders/alice")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    // AC-14: cart rejects the forwarded token; no reserve, no order
    @Test
    void cartRejectingTheTokenIs401WithChallengeAndReservesNothing() throws Exception {
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        productServer.verify(); // no reserve expected, none made
        assertNoOrderRecorded();
    }

    // AC-18: cart failure is 502 without detail
    @Test
    void cartServerErrorIs502CartUnavailable() throws Exception {
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                .andExpect(status().isBadGateway())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.error").value("cart unavailable"));

        assertNoOrderRecorded();
    }

    // AC-18: a cart that cannot be reached
    @Test
    void cartUnreachableIs502CartUnavailable() throws Exception {
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withException(new IOException("down")));

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("cart unavailable"));
    }

    // AC-13: product-service rejects order-service's own credential: 502, not the shopper's 401
    @Test
    void rejectedServiceCredentialIs502ReservationFailedAndKeepsCart() throws Exception {
        stubCart(CART_JSON);
        cartServer.expect(never(), requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE));
        expectReserve(1, withStatus(HttpStatus.UNAUTHORIZED));

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                .andExpect(status().isBadGateway())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.error").value("reservation failed"));

        assertNoOrderRecorded();
    }

    // AC-18: reserve failure is 502 and the loop stops at the first failure
    @Test
    void reserveServerErrorIs502AndStopsAtTheFirstItem() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.INTERNAL_SERVER_ERROR)); // product 2 is never called

        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("reservation failed"));

        productServer.verify();
        assertNoOrderRecorded();
    }

    // AC-19: the order stands when clearing the cart is rejected; the failure is logged without any token
    @Test
    void cartClearRejectedStillReturns201AndLogsTheFailure() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.orderId").value(1001));

            JsonNode line = clearFailedLine(logs);
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.get("downstreamStatus").asInt()).isEqualTo(401);
            assertThat(line.get("service").asText()).isEqualTo("order-service");
            assertThat(LogCapture.text(logs.appEvents())).doesNotContain("test-token").doesNotContain("alice");
        }
        mvc.perform(get("/orders/alice")).andExpect(jsonPath("$", hasSize(1)));
    }

    // AC-19: a clear that times out or cannot connect has no downstream status
    @Test
    void cartClearUnreachableStillReturns201AndLogsWithoutStatus() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withException(new IOException("timed out")));

        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                    .andExpect(status().isCreated());

            JsonNode line = clearFailedLine(logs);
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.has("downstreamStatus")).isFalse();
        }
    }

    // AC-19: a redirect or 304 on the clear is a failed clear too, not a silent success
    @Test
    void cartClearRedirectedStillReturns201AndLogsTheFailure() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.FOUND));

        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                    .andExpect(status().isCreated());

            JsonNode line = clearFailedLine(logs);
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.get("downstreamStatus").asInt()).isEqualTo(302);
        }
    }

    // OPS-8: the checkout event on success carries the order id and a duration, and no username or token
    @Test
    void confirmedCheckoutLogsOneCheckoutEvent() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withSuccess());

        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH))
                    .andExpect(status().isCreated());

            JsonNode line = eventLine(logs, "checkout");
            assertThat(line.get("outcome").asText()).isEqualTo("confirmed");
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.has("downstreamStatus")).isFalse();
            assertThat(line.get("durationMs").asLong()).isNotNegative();
            assertThat(LogCapture.text(logs.appEvents())).doesNotContain("test-token").doesNotContain("alice");
        }
    }

    // OPS-8: a failed checkout logs its outcome and the downstream status, with no order id
    @Test
    void emptyCartLogsTheEmptyCartOutcome() throws Exception {
        stubCart("{\"user\":\"alice\",\"items\":[],\"total\":0.0}");

        assertFailureEvent("empty_cart", null);
    }

    @Test
    void rejectedTokenLogsTheTokenRejectedOutcome() throws Exception {
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertFailureEvent("token_rejected", 401);
    }

    @Test
    void cartFailureLogsTheCartUnavailableOutcome() throws Exception {
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertFailureEvent("cart_unavailable", 500);
    }

    @Test
    void insufficientStockLogsTheInsufficientStockOutcome() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"only 1 left of Pen\"}"));

        assertFailureEvent("insufficient_stock", 409);
    }

    @Test
    void reserveFailureLogsTheReservationFailedOutcome() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertFailureEvent("reservation_failed", 500);
    }

    @Test
    void rejectedServiceCredentialLogsItsOwnOutcome() throws Exception {
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.UNAUTHORIZED));

        assertFailureEvent("service_credential_rejected", 401);
    }

    private void assertFailureEvent(String outcome, Integer downstreamStatus) throws Exception {
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH));

            JsonNode line = eventLine(logs, "checkout");
            assertThat(line.get("outcome").asText()).isEqualTo(outcome);
            assertThat(line.has("orderId")).isFalse();
            if (downstreamStatus == null) {
                assertThat(line.has("downstreamStatus")).isFalse();
            } else {
                assertThat(line.get("downstreamStatus").asInt()).isEqualTo(downstreamStatus);
            }
            assertThat(line.get("durationMs").asLong()).isNotNegative();
            assertThat(LogCapture.text(logs.appEvents())).doesNotContain("test-token").doesNotContain("alice");
        }
    }

    private static JsonNode clearFailedLine(LogCapture logs) throws Exception {
        return eventLine(logs, "cart_clear_failed");
    }

    /** The one JSON log line with the given {@code event}; fails if there is none or more than one. */
    private static JsonNode eventLine(LogCapture logs, String event) throws Exception {
        List<JsonNode> lines = new ArrayList<>();
        for (ILoggingEvent e : logs.appEvents()) {
            if (e.getFormattedMessage().startsWith("{")) {
                JsonNode line = new ObjectMapper().readTree(e.getFormattedMessage());
                if (event.equals(line.path("event").asText())) {
                    lines.add(line);
                }
            }
        }
        assertThat(lines).hasSize(1);
        return lines.get(0);
    }

    // the cart is now read for the token's owner: GET /cart/me
    private void stubCart(String json) {
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", AUTH))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    // AC-7
    @Test
    void checkoutReservesStockCreatesOrderAndClearsCart() throws Exception {
        stubCart(CART_JSON);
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
        stubCart("{\"user\":\"bob\",\"items\":[],\"total\":0.0}");

        mvc.perform(post("/orders/bob/checkout").header("Authorization", AUTH)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("cart is empty"));

        cartServer.verify();
        productServer.verify();
    }

    // AC-10
    @Test
    void checkoutPassesThroughReservationClientErrorAndKeepsCart() throws Exception {
        stubCart(CART_JSON);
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
        stubCart(CART_JSON);
        productServer.expect(requestTo(PRODUCTS + "/products/1/reserve")).andRespond(withSuccess());
        productServer.expect(requestTo(PRODUCTS + "/products/2/reserve")).andRespond(withSuccess());
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withSuccess());
        mvc.perform(post("/orders/alice/checkout").header("Authorization", AUTH)).andExpect(status().isCreated());
    }
}
