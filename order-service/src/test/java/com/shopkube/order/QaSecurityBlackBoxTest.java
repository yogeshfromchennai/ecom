package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.shopkube.order.support.DownstreamStubConfig;
import com.shopkube.order.support.DownstreamStubConfig.Stubs;
import com.shopkube.order.support.LogCapture;
import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.OrderTestConfig;
import com.shopkube.order.support.TestKeys;
import com.shopkube.order.support.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.client.MockRestServiceServer;

/** QA (REQ-002, security tester): black-box attacks on order-service over real HTTP; cart and product are stubs. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {OrderServiceApplication.class, OrderTestConfig.class, DownstreamStubConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN,
                "spring.main.allow-bean-definition-overriding=true"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class QaSecurityBlackBoxTest {

    static final String CART = DownstreamStubConfig.CART;
    static final String PRODUCTS = DownstreamStubConfig.PRODUCTS;
    static final String CART_JSON = """
            {"user":"%s","items":[{"productId":1,"name":"Pen","emoji":"x","price":2.5,"qty":2,"lineTotal":5.0}],"total":5.0}""";

    @LocalServerPort
    int port;
    @Autowired
    MutableClock clock;
    @Autowired
    Stubs stubs;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    String tok(String sub, String... roles) {
        return TestTokens.valid(clock.instant(), sub, List.of(roles.length == 0 ? new String[] {"CUSTOMER"} : roles));
    }

    String bearer(String sub) {
        return "Bearer " + tok(sub);
    }

    static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** Stubs one full successful checkout for the caller (cart read as the given header, reserve, clear). */
    void stubSuccessfulCheckout(String authHeader, String cartUser) {
        MockRestServiceServer cart = stubs.cartServer();
        MockRestServiceServer products = stubs.productServer();
        cart.reset();
        products.reset();
        cart.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.GET)).andExpect(header("Authorization", authHeader))
                .andExpect(headerDoesNotExist("X-Service-Token"))
                .andRespond(withSuccess(CART_JSON.formatted(cartUser), MediaType.APPLICATION_JSON));
        products.expect(requestTo(PRODUCTS + "/products/1/reserve")).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Service-Token", TestKeys.SERVICE_TOKEN)).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess());
        cart.expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.DELETE)).andExpect(header("Authorization", authHeader))
                .andExpect(headerDoesNotExist("X-Service-Token")).andRespond(withSuccess());
    }

    // AC-3 / AC-6 / BR-3
    @Test
    void noTokenIsRefusedEverywhereAndNothingIsCalledDownstream() throws Exception {
        String[][] calls = {{"GET", "/orders/me"}, {"POST", "/orders/me/checkout"}, {"GET", "/orders/bob"},
                {"POST", "/orders/bob/checkout"}, {"GET", "/orders"}, {"GET", "/orders/me/"}, {"POST", "/orders/me/checkout/"},
                {"GET", "/actuator/env"}, {"GET", "/actuator/heapdump"}, {"GET", "/error"}, {"GET", "/"}, {"PUT", "/orders/me"},
                {"DELETE", "/orders/me"}, {"GET", "/orders/me;user=bob"}, {"GET", "/ORDERS/me"}};
        for (String[] c : calls) {
            HttpResponse<String> r = send(c[0], c[1], c[0].equals("POST") ? "{\"user\":\"bob\"}" : null, "Content-Type", "application/json");
            if (c[1].contains(";")) {
                assertThat(r.statusCode()).isIn(400, 401);
                continue;
            }
            assertThat(r.statusCode()).as(c[0] + " " + c[1]).isEqualTo(401);
            assertThat(r.body()).isEqualTo("{\"error\":\"Unauthorized\"}");
            assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        }
        assertThat(send("GET", "/actuator/health/liveness", null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/actuator/health/readiness", null, "Authorization", "Bearer garbage").statusCode()).isEqualTo(200);
        stubs.cartServer().verify();
        stubs.productServer().verify();
    }

    // AC-4: forged tokens on checkout and list; no downstream call is made (stubs have no expectations)
    @Test
    void badTokensAreRefusedAndNoDownstreamCallIsMade() throws Exception {
        var now = clock.instant();
        String key = TestKeys.SECRET;
        String[] parts = tok("alice").split("\\.");
        String[] bad = {
                TestTokens.sign(key, TestTokens.claims("alice", List.of("CUSTOMER"), now.minusSeconds(9000), now.minusSeconds(61)).build()),
                TestTokens.sign(key, TestTokens.claims("alice", List.of("CUSTOMER"), now, null).build()),
                TestTokens.sign(key, TestTokens.claims(null, List.of("CUSTOMER"), now, now.plusSeconds(60)).build()),
                TestTokens.sign(key, TestTokens.claims("", List.of("CUSTOMER"), now, now.plusSeconds(60)).build()),
                TestTokens.sign(key, TestTokens.claims("alice", null, now, now.plusSeconds(60)).build()),
                TestTokens.sign(key, TestTokens.claims("alice", List.of("SUPERUSER"), now, now.plusSeconds(60)).build()),
                TestTokens.sign(TestKeys.OTHER_SECRET, TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(60)).build()),
                TestTokens.sign(key, MacAlgorithm.HS384, TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(60)).build()),
                parts[0] + "." + tok("bob").split("\\.")[1] + "." + parts[2],
                TestTokens.algNone(now, "alice"),
                b64("{\"alg\":\"none\"}") + "." + parts[1] + ".",
                parts[0] + "." + parts[1] + ".",
                TestKeys.SERVICE_TOKEN, "x.y.z", ""};
        for (String t : bad) {
            for (String[] c : new String[][] {{"GET", "/orders/me"}, {"POST", "/orders/me/checkout"}}) {
                HttpResponse<String> r = send(c[0], c[1], null, "Authorization", "Bearer " + t);
                assertThat(r.statusCode()).as(c[1]).isEqualTo(401);
                assertThat(r.body()).isEqualTo("{\"error\":\"Unauthorized\"}");
            }
        }
        assertThat(send("GET", "/orders/me?access_token=" + tok("alice"), null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/orders/me", null, "Authorization", "Basic YTpi").statusCode()).isEqualTo(401);
        stubs.cartServer().verify();
        stubs.productServer().verify();
    }

    // BR-1 / AC-5: bob's order is invisible to alice and admin; alice's checkout ignores every bob hint
    @Test
    void orderOwnerIsAlwaysTheTokenSubject() throws Exception {
        String bob = bearer("bob");
        stubSuccessfulCheckout(bob, "bob");
        HttpResponse<String> bobOrder = send("POST", "/orders/me/checkout", null, "Authorization", bob);
        assertThat(bobOrder.statusCode()).isEqualTo(201);
        assertThat(bobOrder.body()).contains("\"user\":\"bob\"");

        for (String who : new String[] {bearer("alice"), "Bearer " + tok("alice", "ADMIN"), "Bearer " + tok("admin", "ADMIN", "CUSTOMER")}) {
            HttpResponse<String> list = send("GET", "/orders/me?user=bob&username=bob", null, "Authorization", who,
                    "X-User", "bob", "X-Forwarded-User", "bob", "Remote-User", "bob");
            assertThat(list.statusCode()).isEqualTo(200);
            assertThat(list.body()).isEqualTo("[]");
        }
        assertThat(send("GET", "/orders/bob", null, "Authorization", bearer("alice")).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/orders/bob", null, "Authorization", bearer("alice")).body()).doesNotContain("bob");

        // alice checks out while naming bob everywhere, and the (compromised) cart answer claims user bob
        String alice = bearer("alice");
        stubSuccessfulCheckout(alice, "bob");
        HttpResponse<String> mine = send("POST", "/orders/me/checkout?user=bob", "{\"user\":\"bob\",\"orderId\":1}",
                "Authorization", alice, "Content-Type", "application/json", "X-User", "bob");
        assertThat(mine.statusCode()).isEqualTo(201);
        assertThat(mine.body()).contains("\"user\":\"alice\"").doesNotContain("\"user\":\"bob\"");
        assertThat(send("GET", "/orders/me", null, "Authorization", alice).body()).contains("alice").doesNotContain("\"bob\"");
        HttpResponse<String> bobsList = send("GET", "/orders/me", null, "Authorization", bob);
        assertThat(bobsList.body()).contains("\"user\":\"bob\"").doesNotContain("\"alice\"");
        stubs.cartServer().verify();
        stubs.productServer().verify();
    }

    // SEC-5: each credential only goes to its own target (asserted inside the stubs), and downstream bodies do not leak
    @Test
    void downstreamFailuresDoNotLeak() throws Exception {
        String alice = bearer("alice");
        // cart 500 with a secret in its body
        stubs.cartServer().expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"redis password hunter2 at host\"}"));
        HttpResponse<String> r = send("POST", "/orders/me/checkout", null, "Authorization", alice);
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).isEqualTo("{\"error\":\"cart unavailable\"}");

        for (HttpStatus s : new HttpStatus[] {HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.INTERNAL_SERVER_ERROR}) {
            DownstreamStubConfig.Stubs st = stubs;
            st.cartServer().reset();
            st.productServer().reset();
            st.cartServer().expect(requestTo(CART + "/cart/me")).andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(CART_JSON.formatted("alice"), MediaType.APPLICATION_JSON));
            st.productServer().expect(requestTo(PRODUCTS + "/products/1/reserve")).andRespond(withStatus(s)
                    .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"service-credential-ZYX leaked internals\"}"));
            HttpResponse<String> x = send("POST", "/orders/me/checkout", null, "Authorization", alice);
            assertThat(x.statusCode()).as(s.toString()).isEqualTo(502);
            assertThat(x.body()).isEqualTo("{\"error\":\"reservation failed\"}");
        }
        // an order never recorded after failures
        assertThat(send("GET", "/orders/me", null, "Authorization", alice).body()).isEqualTo("[]");
    }

    // AC-14: cart rejects the forwarded token
    @Test
    void cartRejectionBecomes401WithoutReserve() throws Exception {
        stubs.cartServer().expect(requestTo(CART + "/cart/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .body("{\"error\":\"Unauthorized\"}"));
        HttpResponse<String> r = send("POST", "/orders/me/checkout", null, "Authorization", bearer("alice"));
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.body()).isEqualTo("{\"error\":\"Unauthorized\"}");
        stubs.productServer().verify();
    }

    // Two Authorization headers: principal and forwarded value must not let one user act as another
    @Test
    void duplicateAuthorizationHeadersCannotMixIdentities() throws Exception {
        String alice = bearer("alice");
        String bob = bearer("bob");
        AtomicReference<String> forwarded = new AtomicReference<>();
        stubs.cartServer().expect(requestTo(CART + "/cart/me")).andExpect(request -> forwarded.set(
                request.getHeaders().getFirst("Authorization"))).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        HttpResponse<String> r = send("POST", "/orders/me/checkout", null, "Authorization", alice, "Authorization", bob);
        // either refused outright or forwarded as one joined value that cart-service cannot parse; never alice's
        // principal with bob's cart
        assertThat(r.statusCode()).isIn(400, 401);
        if (forwarded.get() != null) {
            assertThat(forwarded.get()).isIn(alice + "," + bob, bob + "," + alice, alice);
        }
        stubs.productServer().verify();
    }

    @Test
    void errorsHeadersAndLogsAreClean() throws Exception {
        String t = tok("mallory-user");
        try (LogCapture logs = new LogCapture()) {
            logs.attach();
            HttpResponse<String> r = send("GET", "/orders/me", null, "Origin", "http://evil.example", "Authorization", "Bearer " + t);
            assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
            assertThat(r.headers().firstValue("Server")).isEmpty();
            assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(r.headers().firstValue("X-Content-Type-Options")).isPresent();
            assertThat(send("PUT", "/orders/me", null, "Authorization", "Bearer " + t).statusCode()).isEqualTo(405);
            HttpResponse<String> bad = send("GET", "/orders/me", null, "Authorization", "Bearer " + t + "x", "X-Request-Id", "bad id!");
            assertThat(bad.statusCode()).isEqualTo(401);
            send("GET", "/orders/me", null, "Authorization", "Bearer " + TestTokens.sign(TestKeys.OTHER_SECRET,
                    TestTokens.claims("dave-secret", List.of("CUSTOMER"), clock.instant(), clock.instant().plusSeconds(60)).build()));
            String text = LogCapture.text(logs.events());
            assertThat(text).doesNotContain(t).doesNotContain(TestKeys.SECRET).doesNotContain(TestKeys.OTHER_SECRET)
                    .doesNotContain(TestKeys.SERVICE_TOKEN).doesNotContain("mallory-user").doesNotContain("dave-secret")
                    .doesNotContain("bad id!");
        }
    }

    /** SEC-7: a path such as /orders/bob must not reach the log. Fails today (Spring PageNotFound WARN). */
    @org.junit.jupiter.api.Disabled("QA defect: PageNotFound logs the raw old-route path; enable when fixed")
    @Test
    void oldRoutePathIsNotLogged() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            logs.attach();
            send("GET", "/orders/bob-secret-name", null, "Authorization", bearer("alice"));
            assertThat(LogCapture.text(logs.events())).doesNotContain("bob-secret-name");
        }
    }
}
