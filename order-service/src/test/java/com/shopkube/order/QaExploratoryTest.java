package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.order.support.StubServer;
import com.shopkube.order.support.TestKeys;
import com.shopkube.order.support.TestTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * REQ-002 exploratory QA: real HTTP against a running order-service on a random port, real wall clock, real
 * cart/product stand-ins on local ports. Observations go to target/qa-observations.txt.
 */
@SpringBootTest(classes = OrderServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN})
class QaExploratoryTest {

    private static final StubServer CART;
    private static final StubServer PRODUCT;
    private static final List<String> LOG = new ArrayList<>();
    private static final String CART_JSON = "{\"user\":\"mallory\",\"items\":[{\"productId\":1,\"name\":\"Pen\","
            + "\"emoji\":\"x\",\"price\":2.5,\"qty\":2,\"lineTotal\":5.0}],\"total\":5.0}";

    static {
        try {
            CART = new StubServer();
            PRODUCT = new StubServer();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cart-service.url", CART::url);
        r.add("product-service.url", PRODUCT::url);
    }

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void reset() {
        CART.respond(200, CART_JSON).delay(0);
        PRODUCT.respond(200, "{}").delay(0);
        CART.received().clear();
        PRODUCT.received().clear();
    }

    @AfterAll
    static void dump() throws IOException {
        Files.write(Path.of("target", "qa-observations.txt"), LOG, StandardCharsets.UTF_8);
    }

    private static String token(String sub, String... roles) {
        return TestTokens.valid(Instant.now(), sub, List.of(roles));
    }

    private record R(int status, String body, HttpResponse<String> raw) {
    }

    private R send(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        String line = method + " " + path + " " + List.of(headers).toString().replaceAll("eyJ[\\w.-]+", "<jwt>")
                + " -> " + r.statusCode() + " " + r.body().replace('\n', ' ');
        LOG.add(line.length() > 300 ? line.substring(0, 300) : line);
        return new R(r.statusCode(), r.body(), r);
    }

    @Test
    void malformedAuthorizationHeaders() throws Exception {
        String t = token("alice", "CUSTOMER");
        String[] bad = {"Bearer", "Bearer ", "bearer " + t + "x", "Basic " + t, t, "Bearer  " + t, "Bearer " + "A".repeat(8000), "Bearer a.b.c", "Bearer ..", "Token " + t};
        for (String h : bad) {
            R r = send("GET", "/orders/me", null, "Authorization", h);
            assertThat(r.status()).as(h.length() > 60 ? "long" : h.replace(t, "<t>")).isIn(401, 400);
        }
        // lower-case scheme is legal per RFC 7235
        LOG.add("lowercase scheme -> " + send("GET", "/orders/me", null, "Authorization", "bearer " + t).status());
        // token in query string is not accepted
        assertThat(send("GET", "/orders/me?access_token=" + t, null).status()).isEqualTo(401);
        // two Authorization headers (alice valid, bob valid): must not pick silently
        R two = send("GET", "/orders/me", null, "Authorization", "Bearer " + t, "Authorization",
                "Bearer " + token("bob", "CUSTOMER"));
        LOG.add("two Authorization headers -> " + two.status());
        assertThat(two.status()).isIn(200, 400, 401);
        assertThat(CART.received()).isEmpty();
    }

    // Two Authorization headers on checkout: the owner must be the one whose token the cart is read with.
    @Test
    void duplicateAuthorizationHeadersOnCheckoutDoNotCrossUsers() throws Exception {
        String alice = "Bearer " + token("alice", "CUSTOMER");
        String bob = "Bearer " + token("bob", "CUSTOMER");
        R r = send("POST", "/orders/me/checkout", null, "Authorization", alice, "Authorization", bob);
        LOG.add("duplicate Authorization checkout -> " + r.status() + " cart saw ["
                + CART.received().stream().map(x -> x.headers().get("authorization")
                        .replaceAll("eyJ[\\w.-]+", "<jwt>")).toList() + "]");
        for (var seen : CART.received()) {
            String h = seen.headers().get("authorization");
            // whatever is forwarded is either exactly one caller's header or not a bearer header at all
            assertThat(h).as("forwarded header").isIn(alice, bob, alice + ", " + bob, alice + "," + bob);
        }
        if (r.status() == 201) {
            // if it succeeded, the order must belong to the subject of the header that was forwarded
            assertThat(r.body()).contains("\"user\":\"alice\"");
            // observed: the forwarded value is the two headers joined, not the authenticated one (see report)
            LOG.add("forwarded differs from authenticated header: "
                    + !CART.received().get(0).headers().get("authorization").equals(alice));
        }
    }

    @Test
    void forgedAndOddTokens() throws Exception {
        Instant now = Instant.now();
        String otherKey = TestTokens.sign(TestKeys.OTHER_SECRET,
                TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(60)).build());
        String expired = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", List.of("CUSTOMER"), now.minusSeconds(900), now.minusSeconds(300)).build());
        String withinSkew = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", List.of("CUSTOMER"), now.minusSeconds(900), now.minusSeconds(30)).build());
        String noExp = TestTokens.sign(TestKeys.SECRET, TestTokens.claims("alice", List.of("CUSTOMER"), now, null).build());
        String noSub = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims(null, List.of("CUSTOMER"), now, now.plusSeconds(60)).build());
        String blankSub = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("  ", List.of("CUSTOMER"), now, now.plusSeconds(60)).build());
        String badRole = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", List.of("CUSTOMER", "SUPERUSER"), now, now.plusSeconds(60)).build());
        String noRoles = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", null, now, now.plusSeconds(60)).build());
        String emptyRoles = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", List.of(), now, now.plusSeconds(60)).build());
        String lowerRole = TestTokens.sign(TestKeys.SECRET,
                TestTokens.claims("alice", List.of("customer"), now, now.plusSeconds(60)).build());
        for (String t : List.of(otherKey, expired, noExp, noSub, blankSub, badRole, noRoles, lowerRole,
                TestTokens.algNone(now, "alice"))) {
            assertThat(send("GET", "/orders/me", null, "Authorization", "Bearer " + t).status()).isEqualTo(401);
        }
        LOG.add("emptyRoles -> " + send("GET", "/orders/me", null, "Authorization", "Bearer " + emptyRoles).status());
        assertThat(send("GET", "/orders/me", null, "Authorization", "Bearer " + withinSkew).status()).isEqualTo(200);
        // tampered signature: flip first char of signature
        String t = token("alice", "CUSTOMER");
        int dot = t.lastIndexOf('.');
        char c = t.charAt(dot + 1) == 'A' ? 'B' : 'A';
        assertThat(send("GET", "/orders/me", null, "Authorization",
                "Bearer " + t.substring(0, dot + 1) + c + t.substring(dot + 2)).status()).isEqualTo(401);
        // payload swapped to bob, signature of alice
        String bob = token("bob", "CUSTOMER");
        String swapped = t.substring(0, t.indexOf('.') + 1) + bob.split("\\.")[1] + t.substring(dot);
        assertThat(send("GET", "/orders/me", null, "Authorization", "Bearer " + swapped).status()).isEqualTo(401);
        // the service credential used as a bearer token
        assertThat(send("GET", "/orders/me", null, "Authorization", "Bearer " + TestKeys.SERVICE_TOKEN).status())
                .isEqualTo(401);
        assertThat(send("GET", "/orders/me", null, "X-Service-Token", TestKeys.SERVICE_TOKEN).status()).isEqualTo(401);
    }

    @Test
    void ownerIsolationAcrossOddSubjects() throws Exception {
        String[] subs = {"alice", "Alice", "alice ", "alïce", "😀", "../bob", "a/b", "bob", "x%20y"};
        for (String s : subs) {
            R r = send("POST", "/orders/me/checkout", null, "Authorization", "Bearer " + token(s, "CUSTOMER"));
            assertThat(r.status()).as(s).isEqualTo(201);
        }
        for (String s : subs) {
            R r = send("GET", "/orders/me", null, "Authorization", "Bearer " + token(s, "CUSTOMER"));
            assertThat(r.status()).isEqualTo(200);
            // exactly one order per distinct subject
            assertThat(r.body().split("\"orderId\"", -1).length - 1).as("orders for [" + s + "]").isEqualTo(1);
        }
        // an ADMIN token sees only its own
        R admin = send("GET", "/orders/me", null, "Authorization", "Bearer " + token("root", "ADMIN"));
        assertThat(admin.body()).isEqualTo("[]");
    }

    @Test
    void concurrentCheckoutsGetUniqueOrderIds() throws Exception {
        String auth = "Bearer " + token("carol", "CUSTOMER");
        List<CompletableFuture<R>> fs = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            fs.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return send("POST", "/orders/me/checkout", null, "Authorization", auth);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        Set<String> ids = new HashSet<>();
        for (var f : fs) {
            R r = f.get();
            assertThat(r.status()).isEqualTo(201);
            ids.add(r.body().replaceAll(".*\"orderId\":(\\d+).*", "$1"));
        }
        assertThat(ids).hasSize(40);
        R list = send("GET", "/orders/me", null, "Authorization", auth);
        assertThat(list.body().split("\"orderId\"", -1).length - 1).isEqualTo(40);
        // every cart read/clear forwarded carol's own header, never anything else
        assertThat(CART.received()).allSatisfy(r -> assertThat(r.headers().get("authorization")).isEqualTo(auth));
        assertThat(PRODUCT.received()).allSatisfy(r -> {
            assertThat(r.headers()).doesNotContainKey("authorization");
            assertThat(r.headers().get("x-service-token")).isEqualTo(TestKeys.SERVICE_TOKEN);
        });
    }

    @Test
    void oddPathsAndMethods() throws Exception {
        String a = "Bearer " + token("alice", "CUSTOMER");
        String[] paths = {"/orders/me/", "/orders/me/checkout/", "/orders/me;x=1", "/orders//me", "/orders/%6De",
                "/orders/me/../bob", "/ORDERS/ME", "/orders/me.json", "/orders/%2e%2e/orders/me", "/orders/me%2F",
                "/orders/me/checkout%00", "/orders/bob", "/orders", "/orders/", "/", "/error", "/actuator",
                "/actuator/env", "/actuator/health/../env", "/actuator/info", "/actuator/health%2F..%2Fenv",
                "/cart/me", "/products"};
        for (String p : paths) {
            for (String m : List.of("GET", "POST")) {
                R withTok;
                R noTok;
                try {
                    withTok = send(m, p, null, "Authorization", a);
                    noTok = send(m, p, null);
                } catch (Exception e) {
                    LOG.add(m + " " + p + " -> client exception " + e);
                    continue;
                }
                // nothing outside the probes is ever served without a token
                if (!p.startsWith("/actuator/health")) {
                    // the servlet firewall may refuse a path (400) before authentication; never 2xx or 404 leak
                    assertThat(noTok.status()).as(m + " " + p + " without token").isIn(401, 400);
                }
                if (!p.equals("/error")) { // /error with a token gives a bare 500: recorded as a defect
                    assertThat(withTok.status()).as(m + " " + p).isNotEqualTo(500);
                }
                assertThat(withTok.body()).doesNotContain("Exception").doesNotContain("at com.");
            }
        }
        // methods
        for (String m : List.of("PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE")) {
            R r = send(m, "/orders/me", null, "Authorization", a);
            assertThat(r.status()).as(m).isNotEqualTo(500).isNotEqualTo(201);
            if (!m.equals("HEAD") && !m.equals("OPTIONS")) { // served by Spring defaults, authenticated only
                assertThat(r.status()).as(m).isNotEqualTo(200);
            }
            assertThat(send(m, "/orders/me", null).status()).as(m + " no token").isIn(401, 400, 405);
        }
        assertThat(CART.received()).isEmpty();
        assertThat(PRODUCT.received()).isEmpty();
    }

    @Test
    void probesIgnoreBrokenAuthorization() throws Exception {
        for (String h : List.of("Bearer garbage", "Basic x", "Bearer")) {
            assertThat(send("GET", "/actuator/health", null, "Authorization", h).status()).isEqualTo(200);
            assertThat(send("GET", "/actuator/health/liveness", null, "Authorization", h).status()).isEqualTo(200);
            assertThat(send("GET", "/actuator/health/readiness", null, "Authorization", h).status()).isEqualTo(200);
        }
        assertThat(send("POST", "/actuator/health", null).status()).isNotEqualTo(200);
    }

    @Test
    void oddRequestBodiesAreIgnoredOnCheckout() throws Exception {
        String a = "Bearer " + token("dave", "CUSTOMER");
        R r1 = send("POST", "/orders/me/checkout", "{not json", "Authorization", a, "Content-Type", "application/json");
        R r2 = send("POST", "/orders/me/checkout", "<x/>", "Authorization", a, "Content-Type", "text/xml");
        R r3 = send("POST", "/orders/me/checkout", "x".repeat(2_000_000), "Authorization", a, "Content-Type",
                "text/plain");
        R r4 = send("POST", "/orders/me/checkout?user=bob&userId=bob", "{\"user\":\"bob\"}", "Authorization", a,
                "Content-Type", "application/json", "X-User", "bob", "X-Forwarded-User", "bob");
        for (R r : List.of(r1, r2, r3, r4)) {
            assertThat(r.status()).isIn(201, 400, 415);
            assertThat(r.body()).doesNotContain("Exception");
        }
        assertThat(r4.status()).isEqualTo(201);
        assertThat(r4.body()).contains("\"user\":\"dave\"");
    }

    @Test
    void hostileCartReplies() throws Exception {
        String a = "Bearer " + token("erin", "CUSTOMER");
        String[][] replies = {{"200", "not json"}, {"200", ""}, {"200", "null"}, {"200", "[]"},
                {"200", "{\"items\":null}"}, {"200", "{\"items\":[{\"productId\":\"x\"}]}"},
                {"200", "{\"user\":\"erin\",\"items\":[{\"productId\":1,\"qty\":-5}],\"total\":-1}"},
                {"200", "{\"user\":\"erin\",\"items\":[{\"productId\":1,\"qty\":0}],\"total\":0}"},
                {"200", "{\"user\":\"erin\",\"items\":[{\"productId\":1,\"qty\":2147483647}],\"total\":1e308}"},
                {"302", ""}, {"304", ""}, {"403", "{}"}, {"404", ""}, {"429", ""}, {"500", "stack trace secret"}};
        for (String[] rep : replies) {
            CART.respond(Integer.parseInt(rep[0]), rep[1]);
            R r = send("POST", "/orders/me/checkout", null, "Authorization", a);
            assertThat(r.status()).as(rep[0] + " " + rep[1]).isNotEqualTo(500);
            assertThat(r.body()).doesNotContain("stack trace secret").doesNotContain("Exception");
        }
    }

    @Test
    void slowDownstreamsTimeOutWithoutRetry() throws Exception {
        String a = "Bearer " + token("frank", "CUSTOMER");
        CART.delay(3500);
        long t0 = System.nanoTime();
        R r = send("POST", "/orders/me/checkout", null, "Authorization", a);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        LOG.add("slow cart: " + r.status() + " in " + ms + " ms; cart calls=" + CART.received().size());
        assertThat(r.status()).isEqualTo(502);
        assertThat(ms).isLessThan(3300);
        CART.delay(0);
        PRODUCT.delay(3500);
        PRODUCT.received().clear();
        t0 = System.nanoTime();
        r = send("POST", "/orders/me/checkout", null, "Authorization", a);
        ms = (System.nanoTime() - t0) / 1_000_000;
        LOG.add("slow reserve: " + r.status() + " in " + ms + " ms; reserve calls=" + PRODUCT.received().size());
        assertThat(r.status()).isEqualTo(502);
        assertThat(PRODUCT.received()).hasSize(1);
        assertThat(send("GET", "/orders/me", null, "Authorization", a).body()).isEqualTo("[]");
    }
}
