package com.shopkube.product;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.product.support.LogCapture;
import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.ProductTestConfig;
import com.shopkube.product.support.TestKeys;
import com.shopkube.product.support.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;

/** QA (REQ-002, security tester): black-box attacks on product-service over real HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {ProductServiceApplication.class, ProductTestConfig.class},
        properties = {"JWT_SECRET=" + TestKeys.SECRET, "RESERVE_SERVICE_TOKEN=" + TestKeys.SERVICE_TOKEN})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class QaSecurityBlackBoxTest {

    @LocalServerPort
    int port;
    @Autowired
    MutableClock clock;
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

    HttpResponse<String> reserve(String path, String... headers) throws Exception {
        String[] h = new String[headers.length + 2];
        h[0] = "Content-Type";
        h[1] = "application/json";
        System.arraycopy(headers, 0, h, 2, headers.length);
        return send("POST", path, "{\"qty\":1}", h);
    }

    String tok(String sub, String... roles) {
        return TestTokens.valid(clock.instant(), sub, List.of(roles));
    }

    int stock(int id) throws Exception {
        String body = send("GET", "/products/" + id, null).body();
        return Integer.parseInt(body.replaceAll(".*\"stock\":(\\d+).*", "$1"));
    }

    // AC-12, BR-4, SEC-3
    @Test
    void shopperCredentialsNeverReserve() throws Exception {
        int before = stock(3);
        assertThat(reserve("/products/3/reserve").statusCode()).isEqualTo(401);
        for (String role : new String[] {"CUSTOMER", "ADMIN"}) {
            HttpResponse<String> r = reserve("/products/3/reserve", "Authorization", "Bearer " + tok("alice", role));
            assertThat(r.statusCode()).as(role).isEqualTo(403);
            assertThat(r.body()).isEqualTo("{\"error\":\"Forbidden\"}");
        }
        // a user named like the service, with every role, and sub tricks
        for (String sub : new String[] {"order-service", "service", "SERVICE_RESERVE", "order-service "}) {
            assertThat(reserve("/products/3/reserve", "Authorization", "Bearer " + tok(sub, "ADMIN", "CUSTOMER"))
                    .statusCode()).as(sub).isEqualTo(403);
        }
        // JWT claims that look like authorities
        String forged = TestTokens.sign(TestKeys.SECRET, TestTokens.claims("alice", List.of("CUSTOMER"), clock.instant(),
                clock.instant().plusSeconds(600)).claim("scope", "SERVICE_RESERVE").claim("authorities", List.of("SERVICE_RESERVE"))
                .claim("scp", List.of("SERVICE_RESERVE")).build());
        assertThat(reserve("/products/3/reserve", "Authorization", "Bearer " + forged).statusCode()).isEqualTo(403);
        // a user token placed in the service header, or the service credential used as a bearer
        assertThat(reserve("/products/3/reserve", "X-Service-Token", tok("alice", "ADMIN")).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "Authorization", "Bearer " + TestKeys.SERVICE_TOKEN).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "Authorization", "Bearer " + TestKeys.SECRET).statusCode()).isEqualTo(401);
        // the credential must not combine with any Authorization header
        for (String auth : new String[] {"Bearer " + tok("alice", "CUSTOMER"), "Bearer junk", "Basic YTpi", "x", "Bearer"}) {
            int s = reserve("/products/3/reserve", "Authorization", auth, "X-Service-Token", TestKeys.SERVICE_TOKEN).statusCode();
            assertThat(s).as(auth).isIn(401, 403);
        }
        // credential in query, cookie, body, wrong header names, differing case or padding
        assertThat(reserve("/products/3/reserve?X-Service-Token=" + TestKeys.SERVICE_TOKEN).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "Cookie", "X-Service-Token=" + TestKeys.SERVICE_TOKEN).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN.toUpperCase()).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN + "x").statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN.substring(1)).statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", " ").statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN, "X-Service-Token", TestKeys.SERVICE_TOKEN)
                .statusCode()).isEqualTo(401);
        assertThat(reserve("/products/3/reserve", "X-Service-Token", "wrong", "X-Service-Token", TestKeys.SERVICE_TOKEN)
                .statusCode()).isEqualTo(401);
        assertThat(stock(3)).isEqualTo(before);
    }

    @Test
    void reserveIsUnreachableByPathVariantsAndOtherMethods() throws Exception {
        int before = stock(4);
        String[] variants = {"/products/4/reserve/", "//products/4/reserve", "/products/4/reserve;x=1", "/products/4/RESERVE",
                "/products/4/reserve.json", "/api/products/4/reserve", "/products/%34/reserve", "/products/4/%72eserve",
                "/products/4/../4/reserve", "/products/4/./reserve", "/products/4/reserve%00", "/products/4/reserve%2f",
                "/products/4//reserve", "/products/4%2freserve"};
        for (String v : variants) {
            HttpResponse<String> r = reserve(v, "Authorization", "Bearer " + tok("alice", "ADMIN"));
            assertThat(r.statusCode()).as("user token " + v).isNotIn(200, 201, 204);
            HttpResponse<String> n = reserve(v);
            assertThat(n.statusCode()).as("no token " + v).isNotIn(200, 201, 204);
        }
        for (String m : new String[] {"GET", "PUT", "DELETE", "PATCH", "OPTIONS", "HEAD"}) {
            HttpResponse<String> r = send(m, "/products/4/reserve", null, "X-Service-Token", TestKeys.SERVICE_TOKEN);
            assertThat(r.statusCode()).as(m).isNotEqualTo(200);
        }
        assertThat(stock(4)).isEqualTo(before);
    }

    @Test
    void validCredentialStillWorksAndRejectsBadBodies() throws Exception {
        int before = stock(5);
        assertThat(reserve("/products/5/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN).statusCode()).isEqualTo(200);
        assertThat(stock(5)).isEqualTo(before - 1);
        for (String body : new String[] {"{\"qty\":0}", "{\"qty\":-5}", "{\"qty\":99999}", "{\"qty\":\"x\"}", "{bad", "", "[]"}) {
            HttpResponse<String> r = send("POST", "/products/5/reserve", body, "X-Service-Token", TestKeys.SERVICE_TOKEN,
                    "Content-Type", "application/json");
            assertThat(r.statusCode()).as(body).isIn(400, 409);
            assertThat(r.body()).as(body).doesNotContain("Exception").doesNotContain("com.shopkube").doesNotContain("\"x\"");
        }
        assertThat(stock(5)).isEqualTo(before - 1);
        assertThat(send("POST", "/products/abc/reserve", "{\"qty\":1}", "X-Service-Token", TestKeys.SERVICE_TOKEN,
                "Content-Type", "application/json").statusCode()).isEqualTo(400);
    }

    // BR-3, AC-11
    @Test
    void publicReadsAreOpenAndEverythingElseIsNot() throws Exception {
        assertThat(send("GET", "/products", null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/products/1", null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/products/1", null, "Authorization", "Bearer garbage").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/products", null, "Authorization", "Bearer " + tok("alice", "CUSTOMER")).statusCode()).isEqualTo(200);
        for (String[] c : new String[][] {{"POST", "/products"}, {"PUT", "/products/1"}, {"DELETE", "/products/1"},
                {"PATCH", "/products/1"}, {"GET", "/actuator/env"}, {"GET", "/actuator/heapdump"}, {"GET", "/actuator"},
                {"GET", "/error"}, {"GET", "/v3/api-docs"}, {"GET", "/"}, {"GET", "/products/1/reserve"},
                {"GET", "/products/1/stock"}, {"POST", "/actuator/health/liveness"}}) {
            HttpResponse<String> r = send(c[0], c[1], c[0].equals("GET") ? null : "{}", "Content-Type", "application/json");
            assertThat(r.statusCode()).as(c[0] + " " + c[1]).isEqualTo(401);
        }
        for (String p : new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            assertThat(send("GET", p, null).statusCode()).as(p).isEqualTo(200);
        }
    }

    /** SEC-7, D2: an unmapped path such as /cart/bob must not reach the log (PageNotFound logger is OFF). */
    @Test
    void unmappedPathIsNotLogged() throws Exception {
        try (LogCapture logs = new LogCapture()) {
            send("GET", "/cart/bob-secret-name", null, "Authorization", "Bearer " + tok("alice", "CUSTOMER"));
            assertThat(LogCapture.text(logs.events())).doesNotContain("bob-secret-name");
        }
    }

    @Test
    void headersCorsAndLogs()throws Exception {
        HttpResponse<String> r = send("GET", "/products", null, "Origin", "http://evil.example");
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        assertThat(r.headers().firstValue("Server")).isEmpty();
        assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
        try (LogCapture logs = new LogCapture()) {
            String t = tok("mallory-user", "ADMIN");
            reserve("/products/1/reserve", "Authorization", "Bearer " + t);
            reserve("/products/1/reserve", "X-Service-Token", "guess-credential-value");
            reserve("/products/1/reserve", "X-Service-Token", TestKeys.SERVICE_TOKEN, "X-Request-Id", "bad id!");
            String text = LogCapture.text(logs.events());
            assertThat(text).doesNotContain(t).doesNotContain("mallory-user").doesNotContain("guess-credential-value")
                    .doesNotContain(TestKeys.SERVICE_TOKEN).doesNotContain(TestKeys.SECRET).doesNotContain("bad id!");
        }
    }
}
