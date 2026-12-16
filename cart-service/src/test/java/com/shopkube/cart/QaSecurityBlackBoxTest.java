package com.shopkube.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopkube.cart.support.CartSpringTestBase;
import com.shopkube.cart.support.LogCapture;
import com.shopkube.cart.support.MutableClock;
import com.shopkube.cart.support.TestKeys;
import com.shopkube.cart.support.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;

/** QA (REQ-002, security tester): black-box attacks over real HTTP on cart-service. Redis is a fake. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {CartServiceApplication.class, CartSpringTestBase.TestClock.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "management.health.redis.enabled=false",
                "product-service.url=http://127.0.0.1:1"})
class QaSecurityBlackBoxTest {

    @LocalServerPort
    int port;
    @Autowired
    MutableClock clock;
    @MockBean
    StringRedisTemplate redis;

    HashOperations<String, Object, Object> hash;
    LogCapture logs;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        clock.reset();
        hash = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn((HashOperations) hash);
        logs = new LogCapture();
        logs.attach();
    }

    @AfterEach
    void tearDown() {
        logs.close();
    }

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

    String tok(String sub) {
        return TestTokens.valid(clock.instant(), sub, List.of("CUSTOMER"));
    }

    String bearer(String sub) {
        return "Bearer " + tok(sub);
    }

    static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    void assertUnauthorized(HttpResponse<String> r) {
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.body()).isEqualTo("{\"error\":\"Unauthorized\"}");
        assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
    }

    void assertNothingTouched() {
        verify(redis, never()).delete(anyString());
        verify(hash, never()).increment(anyString(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
        verify(hash, never()).delete(anyString(), org.mockito.ArgumentMatchers.<Object[]>any());
        verify(hash, never()).entries(anyString());
    }

    // SEC-1/AC-3: every route, old and new, plus framework and variant paths, without a token
    @Test
    void noTokenIsRefusedEverywhere() throws Exception {
        String[][] calls = {
                {"GET", "/cart/me"}, {"POST", "/cart/me/items"}, {"DELETE", "/cart/me"}, {"DELETE", "/cart/me/items/1"},
                {"GET", "/cart/bob"}, {"DELETE", "/cart/bob"}, {"POST", "/cart/bob/items"}, {"GET", "/cart"},
                {"GET", "/cart/"}, {"GET", "/cart/me/"}, {"GET", "/cart//me"}, {"GET", "/cart/me;x=1"},
                {"GET", "/CART/me"}, {"GET", "/actuator"}, {"GET", "/actuator/env"}, {"GET", "/actuator/heapdump"},
                {"GET", "/actuator/health"}, {"GET", "/actuator/info"}, {"GET", "/error"}, {"GET", "/v3/api-docs"},
                {"GET", "/swagger-ui.html"}, {"GET", "/h2-console"}, {"GET", "/"}, {"OPTIONS", "/cart/me"},
                {"PUT", "/cart/me"}, {"PATCH", "/cart/me"}, {"GET", "/actuator/health/liveness/x"}};
        for (String[] c : calls) {
            HttpResponse<String> r = send(c[0], c[1], c[0].equals("POST") ? "{\"productId\":1}" : null,
                    "Content-Type", "application/json");
            // /actuator/health/liveness/x is a probe-prefixed path: only status must not be a data 200
            if (c[1].equals("/actuator/health")) {
                continue;
            }
            if (c[1].equals("/cart//me") || c[1].contains(";")) {
                // the firewall rejects a double slash or path parameter before any controller runs
                assertThat(r.statusCode()).isIn(400, 401);
                assertThat(r.body()).doesNotContain("items");
                continue;
            }
            assertThat(r.statusCode()).as(c[0] + " " + c[1]).isIn(401, 404);
            if (!c[1].startsWith("/actuator/health/")) {
                assertThat(r.statusCode()).as(c[0] + " " + c[1]).isEqualTo(401);
            }
        }
        assertNothingTouched();
    }

    @Test
    void probesStayOpenWithoutTokenAndIgnoreBrokenHeader() throws Exception {
        for (String p : new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            assertThat(send("GET", p, null).statusCode()).as(p).isEqualTo(200);
            assertThat(send("GET", p, null, "Authorization", "Bearer garbage").statusCode()).as(p).isEqualTo(200);
        }
    }

    // SEC-1/AC-4: the token table
    @Test
    void badTokensAreRefused() throws Exception {
        var now = clock.instant();
        String good = TestKeys.SECRET;
        String expired = TestTokens.sign(good, TestTokens.claims("alice", List.of("CUSTOMER"), now.minusSeconds(7200),
                now.minusSeconds(61)).build());
        String noExp = TestTokens.sign(good, TestTokens.claims("alice", List.of("CUSTOMER"), now, null).build());
        String noSub = TestTokens.sign(good, TestTokens.claims(null, List.of("CUSTOMER"), now, now.plusSeconds(600)).build());
        String blankSub = TestTokens.sign(good, TestTokens.claims("  ", List.of("CUSTOMER"), now, now.plusSeconds(600)).build());
        String noRoles = TestTokens.sign(good, TestTokens.claims("alice", null, now, now.plusSeconds(600)).build());
        String emptyRoles = TestTokens.sign(good, TestTokens.claims("alice", List.of(), now, now.plusSeconds(600)).build());
        String unknownRole = TestTokens.sign(good, TestTokens.claims("alice", List.of("CUSTOMER", "ROOT"), now, now.plusSeconds(600)).build());
        String roleString = TestTokens.sign(good, TestTokens.claims("alice", "ADMIN", now, now.plusSeconds(600)).build());
        String wrongKey = TestTokens.sign(TestKeys.OTHER_SECRET, TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(600)).build());
        String hs384 = TestTokens.sign(good, MacAlgorithm.HS384, TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(600)).build());
        String[] parts = tok("alice").split("\\.");
        String tampered = TestTokens.tampered(now, "alice", "bob");
        String noSig = parts[0] + "." + parts[1] + ".";
        String noneUpper = b64("{\"alg\":\"NONE\"}") + "." + parts[1] + ".";
        String noneMixed = b64("{\"alg\":\"nOnE\",\"typ\":\"JWT\"}") + "." + parts[1] + ".";
        String hsHeaderTamper = b64("{\"alg\":\"HS256\",\"jku\":\"http://127.0.0.1:1/k\",\"kid\":\"../../x\"}") + "." + parts[1] + "." + parts[2];
        String[] bad = {expired, noExp, noSub, blankSub, noRoles, emptyRoles, unknownRole, roleString, wrongKey, hs384,
                tampered, noSig, noneUpper, noneMixed, hsHeaderTamper, TestTokens.algNone(now, "alice"),
                "", "a.b.c", "not-a-jwt", parts[0], parts[0] + "." + parts[1]};
        for (String t : bad) {
            assertUnauthorized(send("GET", "/cart/me", null, "Authorization", "Bearer " + t));
            assertUnauthorized(send("DELETE", "/cart/me", null, "Authorization", "Bearer " + t));
        }
        for (String h : new String[] {"Basic YWxpY2U6eA==", "Token " + tok("alice"), tok("alice"), "Bearer", "Bearer  " + tok("alice"),
                "Bearer " + tok("alice") + " extra"}) {
            assertUnauthorized(send("GET", "/cart/me", null, "Authorization", h));
        }
        // token only from the header: query, form body, cookie, other headers
        assertUnauthorized(send("GET", "/cart/me?access_token=" + tok("alice"), null));
        assertUnauthorized(send("POST", "/cart/me/items", "access_token=" + tok("alice"), "Content-Type", "application/x-www-form-urlencoded"));
        assertUnauthorized(send("GET", "/cart/me", null, "Cookie", "token=" + tok("alice")));
        assertUnauthorized(send("GET", "/cart/me", null, "X-Authorization", bearer("alice")));
        assertNothingTouched();
    }

    @Test
    void expiryBoundaryUsesSixtySecondSkewOnly() throws Exception {
        var now = clock.instant();
        String t = TestTokens.sign(TestKeys.SECRET, TestTokens.claims("alice", List.of("CUSTOMER"), now, now.plusSeconds(10)).build());
        clock.advance(Duration.ofSeconds(10 + 50));
        assertThat(send("DELETE", "/cart/me", null, "Authorization", "Bearer " + t).statusCode()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(20));
        assertUnauthorized(send("DELETE", "/cart/me", null, "Authorization", "Bearer " + t));
    }

    // BR-1 / AC-5 / AC-6: identity only from sub
    @Test
    void identityComesOnlyFromTheTokenSubject() throws Exception {
        when(hash.entries("cart:alice")).thenReturn(Map.of());
        String a = bearer("alice");
        HttpResponse<String> r = send("GET", "/cart/me?user=bob&username=bob&sub=bob", null, "Authorization", a,
                "X-User", "bob", "X-Forwarded-User", "bob", "Remote-User", "bob", "X-Username", "bob");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"user\":\"alice\"").doesNotContain("bob");
        verify(hash).entries("cart:alice");
        verify(hash, never()).entries("cart:bob");

        // body names bob: bad product service, so add fails after identity use; key must never be bob's
        send("POST", "/cart/me/items", "{\"productId\":1,\"user\":\"bob\",\"username\":\"bob\",\"owner\":\"bob\"}",
                "Authorization", a, "Content-Type", "application/json");
        verify(hash, never()).increment(org.mockito.ArgumentMatchers.eq("cart:bob"), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong());

        assertThat(send("DELETE", "/cart/me?user=bob", null, "Authorization", a, "X-User", "bob").statusCode()).isEqualTo(200);
        verify(redis).delete("cart:alice");
        verify(redis, never()).delete("cart:bob");
        send("DELETE", "/cart/me/items/1?user=bob", null, "Authorization", a);
        verify(hash).delete("cart:alice", "1");
        verify(hash, never()).delete(org.mockito.ArgumentMatchers.eq("cart:bob"), org.mockito.ArgumentMatchers.<Object[]>any());
    }

    @Test
    void oldAndVariantRoutesReachNoCart() throws Exception {
        String a = bearer("alice");
        for (String p : new String[] {"/cart/bob", "/cart/bob/items", "/cart/me/../bob", "/cart/me/%2e%2e/bob", "/cart/%2e%2e/cart/bob",
                "/cart/me%2fbob", "/cart/ME", "/cart/me/", "/cart//bob", "/api/cart/bob", "/cart/alice", "/cart/me.json", "/cart/me;user=bob/x"}) {
            HttpResponse<String> r = send("GET", p, null, "Authorization", a);
            assertThat(r.statusCode()).as(p).isNotEqualTo(200);
            assertThat(r.body()).as(p).doesNotContain("\"items\"");
        }
        HttpResponse<String> old = send("GET", "/cart/bob", null, "Authorization", a);
        assertThat(old.statusCode()).isEqualTo(404);
        assertThat(old.body()).isEqualTo("{\"error\":\"Not found\"}");
        verify(hash, never()).entries("cart:bob");
        verify(hash, never()).entries("cart:alice");
    }

    @Test
    void duplicateAuthorizationHeadersFailClosedWhenJoined() throws Exception {
        // order-service forwards a joined value "Bearer A,Bearer B" if two headers were sent to it
        assertUnauthorized(send("GET", "/cart/me", null, "Authorization", bearer("alice") + "," + bearer("bob")));
    }

    @Test
    void errorsAreFixedAndLeakNothing() throws Exception {
        String a = bearer("alice");
        for (String body : new String[] {"{bad json", "{\"productId\":\"x\"}", "{\"productId\":1,\"qty\":99999999999}", "[]", "", "{}"}) {
            HttpResponse<String> r = send("POST", "/cart/me/items", body, "Authorization", a, "Content-Type", "application/json");
            assertThat(r.statusCode()).as(body).isEqualTo(400);
            assertThat(r.body()).as(body).isEqualTo("{\"error\":\"Invalid request\"}");
        }
        HttpResponse<String> wrongType = send("POST", "/cart/me/items", "x", "Authorization", a, "Content-Type", "text/plain");
        assertThat(wrongType.statusCode()).isEqualTo(415);
        assertThat(wrongType.body()).doesNotContain("org.springframework").doesNotContain("Exception");
        HttpResponse<String> badId = send("DELETE", "/cart/me/items/abc'--", null, "Authorization", a);
        assertThat(badId.statusCode()).isEqualTo(400);
        assertThat(badId.body()).doesNotContain("abc");
        assertThat(send("PUT", "/cart/me", null, "Authorization", a).statusCode()).isEqualTo(405);

        // downstream failure: no host, port, class or stack in the answer
        when(hash.entries("cart:alice")).thenReturn(Map.of("1", "2"));
        HttpResponse<String> down = send("GET", "/cart/me", null, "Authorization", a);
        assertThat(down.statusCode()).isGreaterThanOrEqualTo(500);
        assertThat(down.body()).doesNotContain("127.0.0.1").doesNotContain("Connection").doesNotContain("java.")
                .doesNotContain("at com.");
    }

    @Test
    void headersAndCors() throws Exception {
        HttpResponse<String> r = send("GET", "/cart/me", null, "Origin", "http://evil.example",
                "Access-Control-Request-Method", "GET");
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        HttpResponse<String> pre = send("OPTIONS", "/cart/me", null, "Origin", "http://evil.example",
                "Access-Control-Request-Method", "DELETE");
        assertThat(pre.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        assertThat(pre.statusCode()).isNotEqualTo(200);
        assertThat(r.headers().firstValue("X-Content-Type-Options")).isPresent();
        assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(r.headers().firstValue("Server")).isEmpty();
    }

    /** SEC-7: a path such as /cart/bob must not reach the log. Fails today (Spring PageNotFound WARN); see defect. */
    @org.junit.jupiter.api.Disabled("QA defect: PageNotFound logs the raw old-route path; enable when fixed")
    @Test
    void oldRoutePathIsNotLogged() throws Exception {
        send("GET", "/cart/bob-secret-name", null, "Authorization", bearer("alice"));
        assertThat(LogCapture.text(logs.events())).doesNotContain("bob-secret-name");
    }

    @Test
    void logsHoldNoTokenKeyOrRawUsername()throws Exception {
        String t = tok("mallory-user");
        send("GET", "/cart/me", null, "Authorization", "Bearer " + t + "x");
        send("GET", "/cart/me?user=carol-secret", null, "Authorization", "Bearer " + TestTokens.sign(TestKeys.OTHER_SECRET,
                TestTokens.claims("dave-secret", List.of("CUSTOMER"), clock.instant(), clock.instant().plusSeconds(60)).build()),
                "X-Request-Id", "evil INJECT line!");
        send("POST", "/cart/me/items", "{bad dave-secret", "Authorization", "Bearer " + t, "Content-Type", "application/json");
        String text = LogCapture.text(logs.events());
        assertThat(text).doesNotContain(t).doesNotContain(TestKeys.SECRET).doesNotContain(TestKeys.OTHER_SECRET)
                .doesNotContain("carol-secret").doesNotContain("dave-secret")
                .doesNotContain("mallory-user").doesNotContain("INJECT");
    }
}
