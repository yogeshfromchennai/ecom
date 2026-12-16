package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.shopkube.order.audit.AuditLog;
import com.shopkube.order.security.ServiceCredentialConfig;
import com.shopkube.order.support.StubServer;
import com.shopkube.order.support.TestKeys;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * CartClient and ReservationClient against a real local server, through the clients the application builds
 * (1 s timeout here, so a slow runner does not turn a response test into a timeout; the default is pinned by
 * {@link #defaultTimeoutIsTwoSeconds}): REQ-002 AC-13, AC-14, AC-18, OPS-10, SEC-5, SEC-7.
 */
class DownstreamClientsTest {

    private static final long RESEND_WINDOW_MS = 500;
    private static final String AUTH ="Bearer shopper-token";
    private static final String CART_JSON = """
            {"user":"alice","items":[
              {"productId":1,"name":"Pen","emoji":"x","price":2.5,"qty":2,"lineTotal":5.0}],
             "total":5.0}""";

    private final OrderServiceApplication app = new OrderServiceApplication();
    private StubServer cartStub;
    private StubServer productStub;
    private CartClient cart;
    private ReservationClient reservations;

    @BeforeEach
    void setUp() throws Exception {
        cartStub = new StubServer();
        productStub = new StubServer();
        Duration timeout = Duration.ofSeconds(1);
        cart = new CartClient(app.cartRestClient(cartStub.url(), timeout));
        ServiceCredentialConfig credential = new ServiceCredentialConfig(TestKeys.SERVICE_TOKEN, TestKeys.SECRET,
                new AuditLog(Clock.systemUTC()));
        reservations = new ReservationClient(app.productRestClient(productStub.url(), timeout), credential);
    }

    @AfterEach
    void tearDown() {
        cartStub.close();
        productStub.close();
        MDC.clear();
    }

    private static CheckoutException thrownBy(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(CheckoutException.class);
        return (CheckoutException) thrown;
    }

    /** The call has already failed at the timeout; wait for the window in which a (wrong) resend would arrive. */
    private static void assertSentOnce(StubServer stub) throws InterruptedException {
        Thread.sleep(RESEND_WINDOW_MS);
        assertThat(stub.received()).hasSize(1);
    }

    private static void assertFailure(CheckoutException e, Outcome outcome, HttpStatus status, String message,
            Integer downstream) {
        assertThat(e.outcome()).isEqualTo(outcome);
        assertThat(e.status()).isEqualTo(status);
        assertThat(e.getMessage()).isEqualTo(message);
        assertThat(e.downstreamStatus()).isEqualTo(downstream);
    }

    // ---- cart read

    @Test
    void readsTheCartWithTheShoppersAuthorizationAndNothingElse() {
        cartStub.respond(200, CART_JSON);

        Cart result = cart.read(AUTH);

        assertThat(result.items()).hasSize(1);
        assertThat(result.total()).isEqualTo(5.0);
        StubServer.Received request = cartStub.received().get(0);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/cart/me");
        assertThat(request.headers()).containsEntry("authorization", AUTH);
        assertThat(request.headers()).doesNotContainKey("x-service-token"); // SEC-5
    }

    // AC-14
    @Test
    void cartRejectingTheTokenIs401() {
        cartStub.respond(401, "{\"error\":\"Unauthorized\"}");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.TOKEN_REJECTED, HttpStatus.UNAUTHORIZED,
                "Unauthorized", 401);
    }

    @Test
    void emptyCartIs400() {
        cartStub.respond(200, "{\"user\":\"alice\",\"items\":[],\"total\":0.0}");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.EMPTY_CART, HttpStatus.BAD_REQUEST,
                "cart is empty", null);
    }

    // AC-18
    @Test
    void cartServerErrorIs502() {
        cartStub.respond(500, "{\"error\":\"boom\"}");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", 500);
    }

    @Test
    void cartForbiddenOrNotFoundIs502NotPassedThrough() {
        cartStub.respond(403, "");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", 403);
    }

    @Test
    void cartRedirectIs502() {
        cartStub.respond(302, "");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", 302);
    }

    @Test
    void cartWithNoBodyIs502() {
        cartStub.respond(200, "");

        assertThat(thrownBy(() -> cart.read(AUTH)).outcome()).isEqualTo(Outcome.CART_UNAVAILABLE);
    }

    @Test
    void cartWithoutItemsFieldIs502() {
        cartStub.respond(200, "{\"user\":\"alice\",\"total\":0.0}");

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", 200);
    }

    @Test
    void unreadableCartBodyIs502() {
        cartStub.respond(200, "<html>not json</html>");

        assertThat(thrownBy(() -> cart.read(AUTH)).outcome()).isEqualTo(Outcome.CART_UNAVAILABLE);
    }

    // AC-18
    @Test
    void cartSlowerThanTheTimeoutIs502WithoutADownstreamStatusAndIsNotRetried() throws Exception {
        cartStub.respond(200, CART_JSON).delay(3000);

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", null);
        assertSentOnce(cartStub); // no retry
    }

    @Test
    void cartConnectionRefusedIs502() {
        cartStub.close();

        assertFailure(thrownBy(() -> cart.read(AUTH)), Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY,
                "cart unavailable", null);
    }

    // ---- cart clear

    @Test
    void clearsTheCartWithTheShoppersAuthorization() {
        cartStub.respond(200, "");

        cart.clear(AUTH);

        StubServer.Received request = cartStub.received().get(0);
        assertThat(request.method()).isEqualTo("DELETE");
        assertThat(request.path()).isEqualTo("/cart/me");
        assertThat(request.headers()).containsEntry("authorization", AUTH);
    }

    // AC-19 groundwork: the caller catches RestClientException
    @Test
    void clearFailureIsARestClientException() {
        cartStub.respond(401, "");

        assertThatThrownBy(() -> cart.clear(AUTH)).isInstanceOf(RestClientException.class);
    }

    // AC-19: a redirect or 304 is not a cleared cart
    @Test
    void clearAnsweredWithARedirectIsARestClientExceptionWithItsStatus() {
        cartStub.respond(302, "");

        assertThatThrownBy(() -> cart.clear(AUTH)).isInstanceOf(RestClientResponseException.class)
                .extracting(e -> ((RestClientResponseException) e).getStatusCode().value()).isEqualTo(302);
    }

    // ---- reserve

    @Test
    void reservesWithTheServiceTokenOnlyAndTheQuantity() {
        productStub.respond(200, "");

        reservations.reserve(7, 3);

        StubServer.Received request = productStub.received().get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/products/7/reserve");
        assertThat(request.body()).contains("\"qty\":3");
        assertThat(request.headers()).containsEntry("x-service-token", TestKeys.SERVICE_TOKEN);
        assertThat(request.headers()).doesNotContainKey("authorization"); // SEC-5
    }

    @Test
    void insufficientStockPassesThroughWith409() {
        productStub.respond(409, "{\"error\":\"only 1 left of Pen\"}");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.INSUFFICIENT_STOCK, HttpStatus.CONFLICT,
                "only 1 left of Pen", 409);
    }

    @Test
    void unknownProductPassesThroughWith404() {
        productStub.respond(404, "{\"error\":\"product not found\"}");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED, HttpStatus.NOT_FOUND,
                "product not found", 404);
    }

    @Test
    void conflictWithoutAnErrorStringIs502() {
        productStub.respond(409, "{\"error\":{\"a\":1}}");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED,
                HttpStatus.BAD_GATEWAY, "reservation failed", 409);
    }

    @Test
    void emptyNotFoundBodyIs502() {
        productStub.respond(404, "");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED,
                HttpStatus.BAD_GATEWAY, "reservation failed", 404);
    }

    // AC-13
    @Test
    void serviceCredentialRejectedWith401Is502NotTheShoppers401() {
        productStub.respond(401, "{\"error\":\"Unauthorized\"}");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.SERVICE_CREDENTIAL_REJECTED,
                HttpStatus.BAD_GATEWAY, "reservation failed", 401);
    }

    // AC-13
    @Test
    void serviceCredentialRejectedWith403Is502() {
        productStub.respond(403, "{\"error\":\"Forbidden\"}");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.SERVICE_CREDENTIAL_REJECTED,
                HttpStatus.BAD_GATEWAY, "reservation failed", 403);
    }

    @Test
    void defaultTimeoutIsTwoSeconds() throws Exception {
        for (String bean : new String[] {"cartRestClient", "productRestClient"}) {
            Method method = OrderServiceApplication.class.getDeclaredMethod(bean, String.class, Duration.class);
            Value timeout = method.getParameters()[1].getAnnotation(Value.class);
            assertThat(timeout.value()).as(bean).isEqualTo("${downstream.timeout:2s}");
        }
    }

    // AC-18
    @Test
    void reserveServerErrorIs502() {
        productStub.respond(500, "");

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED,
                HttpStatus.BAD_GATEWAY, "reservation failed", 500);
    }

    @Test
    void reserveRedirectIs502() {
        productStub.respond(302, "");

        assertThat(thrownBy(() -> reservations.reserve(1, 2)).status()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    // AC-18: the reserve is sent once, even when it times out
    @Test
    void reserveSlowerThanTheTimeoutIs502AndIsNotRetried() throws Exception {
        productStub.respond(200, "").delay(3000);

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED,
                HttpStatus.BAD_GATEWAY, "reservation failed", null);
        assertSentOnce(productStub);
    }

    @Test
    void reserveConnectionRefusedIs502() {
        productStub.close();

        assertFailure(thrownBy(() -> reservations.reserve(1, 2)), Outcome.RESERVATION_FAILED,
                HttpStatus.BAD_GATEWAY, "reservation failed", null);
    }

    // ---- request id (OPS-10)

    @Test
    void forwardsTheRequestIdToBothServices() {
        cartStub.respond(200, CART_JSON);
        productStub.respond(200, "");
        MDC.put(AuditLog.REQUEST_ID_KEY, "req-123");

        cart.read(AUTH);
        reservations.reserve(1, 1);

        assertThat(cartStub.received().get(0).headers()).containsEntry("x-request-id", "req-123");
        assertThat(productStub.received().get(0).headers()).containsEntry("x-request-id", "req-123");
    }

    @Test
    void sendsNoRequestIdWhenThereIsNone() {
        cartStub.respond(200, CART_JSON);

        cart.read(AUTH);

        assertThat(cartStub.received().get(0).headers()).doesNotContainKey("x-request-id");
    }

    // ---- SEC-7

    @Test
    void failureMessagesNeverContainCredentials() {
        productStub.respond(401, "");
        cartStub.respond(500, "");

        CheckoutException reserve = thrownBy(() -> reservations.reserve(1, 1));
        CheckoutException read = thrownBy(() -> cart.read(AUTH));

        assertThat(reserve.getMessage()).doesNotContain(TestKeys.SERVICE_TOKEN);
        assertThat(read.getMessage()).doesNotContain("shopper-token");
    }
}
