package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.order.support.DownstreamStubConfig;
import com.shopkube.order.support.DownstreamStubConfig.Stubs;
import com.shopkube.order.support.LogCapture;
import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.OrderTestConfig;
import com.shopkube.order.support.TestKeys;
import com.shopkube.order.support.TestTokens;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * Checkout and order list through the real security chain and controller, with real tokens; cart-service and
 * product-service are stubbed (no network). The user is always the token's {@code sub} (BR-1). A fresh context per
 * test keeps the in-memory orders and order ids apart.
 */
@SpringBootTest(classes = {OrderServiceApplication.class, OrderTestConfig.class, DownstreamStubConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN,
                "spring.main.allow-bean-definition-overriding=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class OrderFlowTest {

    private static final String CART = DownstreamStubConfig.CART;
    private static final String PRODUCTS = DownstreamStubConfig.PRODUCTS;
    private static final String CART_JSON = """
            {"user":"alice","items":[
              {"productId":1,"name":"Pen","emoji":"x","price":2.5,"qty":2,"lineTotal":5.0},
              {"productId":2,"name":"Ink","emoji":"y","price":4.0,"qty":1,"lineTotal":4.0}],
             "total":9.0}""";

    private static final String ALICE = bearer("alice");
    private static final String BOB = bearer("bob");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private Stubs stubs;

    private MockRestServiceServer cartServer;
    private MockRestServiceServer productServer;

    private static String bearer(String sub) {
        return "Bearer " + TestTokens.valid(MutableClock.START, sub, List.of("CUSTOMER"));
    }

    private void servers() {
        cartServer = stubs.cartServer();
        productServer = stubs.productServer();
    }

    private ResultActions checkout(String authorization) throws Exception {
        servers();
        return mvc.perform(post("/orders/me/checkout").header("Authorization", authorization));
    }

    private void expectReserve(int productId, ResponseCreator response) {
        productServer.expect(requestTo(PRODUCTS + "/products/" + productId + "/reserve")).andRespond(response);
    }

    // the cart is read for the token's owner with the caller's own header
    private void stubCart(String json, String authorization) {
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", authorization))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private void stubCart(String json) {
        stubCart(json, ALICE);
    }

    private void expectClear(String authorization, ResponseCreator response) {
        cartServer.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", authorization)).andRespond(response);
    }

    private void expectNoClear() {
        // any DELETE of the cart fails the request and the test
        cartServer.expect(never(), requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE));
    }

    private void assertNoOrderRecorded() throws Exception {
        mvc.perform(get("/orders/me").header("Authorization", ALICE)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    // REQ-002 AC-7: stock reserved per item, order for the token's user, cart cleared, caller's header forwarded
    @Test
    void checkoutReservesStockCreatesOrderAndClearsCart() throws Exception {
        servers();
        stubCart(CART_JSON);
        productServer.expect(requestTo(PRODUCTS + "/products/1/reserve")).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Service-Token", TestKeys.SERVICE_TOKEN))
                .andExpect(headerDoesNotExist("Authorization"))
                .andExpect(content().json("{\"qty\":2}")).andRespond(withSuccess());
        productServer.expect(requestTo(PRODUCTS + "/products/2/reserve")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"qty\":1}")).andRespond(withSuccess());
        expectClear(ALICE, withSuccess());

        checkout(ALICE).andExpect(status().isCreated())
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

    // REQ-002 AC-9
    @Test
    void checkoutOfEmptyCartIsBadRequestAndReservesNothing() throws Exception {
        servers();
        stubCart("{\"user\":\"alice\",\"items\":[],\"total\":0.0}");

        checkout(ALICE).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("cart is empty"));

        cartServer.verify();
        productServer.verify();
        assertNoOrderRecorded();
    }

    // REQ-002 AC-10
    @Test
    void checkoutPassesThroughStockErrorAndKeepsCart() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectNoClear();
        expectReserve(1, withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"only 1 left of Pen\"}"));

        checkout(ALICE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("only 1 left of Pen"));

        assertNoOrderRecorded();
        cartServer.verify();
        productServer.verify();
    }

    // REQ-002 AC-10: an unknown product passes through as 404
    @Test
    void checkoutPassesThroughUnknownProduct() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"product not found\"}"));

        checkout(ALICE).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("product not found"));
    }

    // REQ-002 AC-14: cart rejects the forwarded token; no reserve, no order
    @Test
    void cartRejectingTheTokenIs401WithChallengeAndReservesNothing() throws Exception {
        servers();
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        checkout(ALICE).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        productServer.verify();
        assertNoOrderRecorded();
    }

    // REQ-002 AC-18: cart failure is 502 without detail
    @Test
    void cartServerErrorIs502CartUnavailable() throws Exception {
        servers();
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        checkout(ALICE).andExpect(status().isBadGateway())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.error").value("cart unavailable"));

        assertNoOrderRecorded();
    }

    // REQ-002 AC-18: a cart that cannot be reached
    @Test
    void cartUnreachableIs502CartUnavailable() throws Exception {
        servers();
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withException(new IOException("down")));

        checkout(ALICE).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("cart unavailable"));
    }

    // REQ-002 AC-13: product-service rejects order-service's own credential: 502, not the shopper's 401
    @Test
    void rejectedServiceCredentialIs502ReservationFailedAndKeepsCart() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectNoClear();
        expectReserve(1, withStatus(HttpStatus.UNAUTHORIZED));

        checkout(ALICE).andExpect(status().isBadGateway())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.error").value("reservation failed"));

        assertNoOrderRecorded();
    }

    // REQ-002 AC-18: reserve failure is 502 and the loop stops at the first failure
    @Test
    void reserveServerErrorIs502AndStopsAtTheFirstItem() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectNoClear();
        expectReserve(1, withStatus(HttpStatus.INTERNAL_SERVER_ERROR)); // product 2 is never called

        checkout(ALICE).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("reservation failed"));

        productServer.verify();
        cartServer.verify();
        assertNoOrderRecorded();
    }

    // REQ-002 AC-19: the order stands when clearing the cart is rejected; the failure is logged without any token
    @Test
    void cartClearRejectedStillReturns201AndLogsTheFailure() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(ALICE, withStatus(HttpStatus.UNAUTHORIZED));

        try (LogCapture logs = new LogCapture()) {
            checkout(ALICE).andExpect(status().isCreated()).andExpect(jsonPath("$.orderId").value(1001));

            JsonNode line = eventLine(logs, "cart_clear_failed");
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.get("downstreamStatus").asInt()).isEqualTo(401);
            assertThat(line.get("service").asText()).isEqualTo("order-service");
            assertNoSecrets(logs);
        }
        mvc.perform(get("/orders/me").header("Authorization", ALICE)).andExpect(jsonPath("$", hasSize(1)));
    }

    // REQ-002 AC-19: a clear that times out or cannot connect has no downstream status
    @Test
    void cartClearUnreachableStillReturns201AndLogsWithoutStatus() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(ALICE, withException(new IOException("timed out")));

        try (LogCapture logs = new LogCapture()) {
            checkout(ALICE).andExpect(status().isCreated());

            JsonNode line = eventLine(logs, "cart_clear_failed");
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.has("downstreamStatus")).isFalse();
        }
    }

    // REQ-002 AC-19: a redirect or 304 on the clear is a failed clear too, not a silent success
    @Test
    void cartClearRedirectedStillReturns201AndLogsTheFailure() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(ALICE, withStatus(HttpStatus.FOUND));

        try (LogCapture logs = new LogCapture()) {
            checkout(ALICE).andExpect(status().isCreated());

            JsonNode line = eventLine(logs, "cart_clear_failed");
            assertThat(line.get("downstreamStatus").asInt()).isEqualTo(302);
        }
    }

    // REQ-002 OPS-8, SEC-7: the checkout event on success carries the order id and a duration, no username or token
    @Test
    void confirmedCheckoutLogsOneCheckoutEvent() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(ALICE, withSuccess());

        try (LogCapture logs = new LogCapture()) {
            checkout(ALICE).andExpect(status().isCreated());

            JsonNode line = eventLine(logs, "checkout");
            assertThat(line.get("outcome").asText()).isEqualTo("confirmed");
            assertThat(line.get("orderId").asLong()).isEqualTo(1001);
            assertThat(line.has("downstreamStatus")).isFalse();
            assertThat(line.get("durationMs").asLong()).isNotNegative();
            assertNoSecrets(logs);
        }
    }

    // REQ-002 OPS-8: a failed checkout logs its outcome and the downstream status, with no order id
    @Test
    void emptyCartLogsTheEmptyCartOutcome() throws Exception {
        servers();
        stubCart("{\"user\":\"alice\",\"items\":[],\"total\":0.0}");

        assertFailureEvent("empty_cart", null);
    }

    @Test
    void rejectedTokenLogsTheTokenRejectedOutcome() throws Exception {
        servers();
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertFailureEvent("token_rejected", 401);
    }

    @Test
    void cartFailureLogsTheCartUnavailableOutcome() throws Exception {
        servers();
        cartServer.expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertFailureEvent("cart_unavailable", 500);
    }

    @Test
    void insufficientStockLogsTheInsufficientStockOutcome() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"only 1 left of Pen\"}"));

        assertFailureEvent("insufficient_stock", 409);
    }

    @Test
    void reserveFailureLogsTheReservationFailedOutcome() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertFailureEvent("reservation_failed", 500);
    }

    @Test
    void rejectedServiceCredentialLogsItsOwnOutcome() throws Exception {
        servers();
        stubCart(CART_JSON);
        expectReserve(1, withStatus(HttpStatus.UNAUTHORIZED));

        assertFailureEvent("service_credential_rejected", 401);
    }

    // REQ-002 AC-8: only the caller's orders, newest first; empty list for a user with none
    @Test
    void listReturnsOnlyThatUsersOrdersNewestFirst() throws Exception {
        checkoutAs(ALICE);
        checkoutAs(ALICE);
        checkoutAs(BOB);

        mvc.perform(get("/orders/me").header("Authorization", ALICE)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].orderId").value(1002))
                .andExpect(jsonPath("$[1].orderId").value(1001))
                .andExpect(jsonPath("$[0].user").value("alice"));
        mvc.perform(get("/orders/me").header("Authorization", BOB)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].user").value("bob"));
        mvc.perform(get("/orders/me").header("Authorization", bearer("carol"))).andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.content().json("[]"));
    }

    // REQ-002 AC-5, BR-1: a user name in the query or the cart-service reply never changes the owner
    @Test
    void ownerIsTheTokenSubjectWhateverElseNamesBob() throws Exception {
        servers();
        stubCart(CART_JSON.replace("alice", "bob")); // cart-service's own "user" is not trusted
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(ALICE, withSuccess());

        mvc.perform(post("/orders/me/checkout").param("user", "bob").header("X-User", "bob")
                        .header("Authorization", ALICE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user\":\"bob\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user").value("alice"));

        mvc.perform(get("/orders/me").param("user", "bob").header("Authorization", BOB))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/orders/me").param("user", "bob").header("Authorization", ALICE))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
    }

    // REQ-002 AC-6: the old routes are gone: 404 with a token, any method
    @Test
    void oldUserRoutesAreNotFoundWithAToken() throws Exception {
        checkoutAs(BOB);

        mvc.perform(get("/orders/bob").header("Authorization", ALICE)).andExpect(status().isNotFound())
                .andExpect(MockMvcResultMatchers.content().json("{\"error\":\"Not found\"}", true));
        mvc.perform(post("/orders/bob/checkout").header("Authorization", ALICE)).andExpect(status().isNotFound());
        mvc.perform(delete("/orders/bob").header("Authorization", ALICE)).andExpect(status().isNotFound());
        mvc.perform(put("/orders/bob").header("Authorization", ALICE)).andExpect(status().isNotFound());
        mvc.perform(get("/orders/bob").header("Authorization", BOB)).andExpect(status().isNotFound());
        mvc.perform(get("/orders/me").header("Authorization", BOB)).andExpect(jsonPath("$", hasSize(1)));
    }

    // REQ-002 AC-3: no token on any order route, old or new: 401, nothing changes, no downstream call
    @Test
    void noTokenIs401OnEveryRouteAndTouchesNothing() throws Exception {
        servers();
        for (String path : List.of("/orders/me", "/orders/me/checkout", "/orders/alice", "/orders/alice/checkout")) {
            for (var request : List.of(get(path), post(path), delete(path))) {
                mvc.perform(request).andExpect(status().isUnauthorized())
                        .andExpect(header().string("WWW-Authenticate", "Bearer"))
                        .andExpect(MockMvcResultMatchers.content().json("{\"error\":\"Unauthorized\"}", true));
            }
        }

        cartServer.verify();
        productServer.verify();
        assertNoOrderRecorded();
    }

    private void checkoutAs(String authorization) throws Exception {
        servers();
        cartServer.reset();
        productServer.reset();
        stubCart(CART_JSON, authorization);
        expectReserve(1, withSuccess());
        expectReserve(2, withSuccess());
        expectClear(authorization, withSuccess());
        checkout(authorization).andExpect(status().isCreated());
    }

    private void assertFailureEvent(String outcome, Integer downstreamStatus) throws Exception {
        try (LogCapture logs = new LogCapture()) {
            checkout(ALICE);

            JsonNode line = eventLine(logs, "checkout");
            assertThat(line.get("outcome").asText()).isEqualTo(outcome);
            assertThat(line.has("orderId")).isFalse();
            if (downstreamStatus == null) {
                assertThat(line.has("downstreamStatus")).isFalse();
            } else {
                assertThat(line.get("downstreamStatus").asInt()).isEqualTo(downstreamStatus);
            }
            assertThat(line.get("durationMs").asLong()).isNotNegative();
            assertNoSecrets(logs);
        }
    }

    /** SEC-7: neither a token nor a user name reaches the application log. */
    private static void assertNoSecrets(LogCapture logs) {
        String text = LogCapture.text(logs.appEvents());
        assertThat(text).doesNotContain(ALICE.substring("Bearer ".length())).doesNotContain("alice")
                .doesNotContain(TestKeys.SERVICE_TOKEN).doesNotContain(TestKeys.SECRET);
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
}
