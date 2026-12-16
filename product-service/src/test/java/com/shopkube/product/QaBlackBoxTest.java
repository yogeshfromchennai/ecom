package com.shopkube.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;

/**
 * REQ-002 QA black box for product-service: the whole application started as in production (real HTTP, real
 * security chain, no mocks), driven only through its HTTP surface.
 */
@ExtendWith(OutputCaptureExtension.class)
class QaBlackBoxTest {

    private static final String KEY = "qa-only-signing-key-0123456789-abcdefghijklmnop";
    private static final String SERVICE = "qa-only-service-credential-9876543210-zyxwvut";
    private static final String UNAUTHORIZED = "{\"error\":\"Unauthorized\"}";

    private final HttpClient http = HttpClient.newHttpClient();
    private ConfigurableApplicationContext app;
    private String base;

    @BeforeEach
    void start() {
        app = boot(KEY, SERVICE);
        base = "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
    }

    @AfterEach
    void stop() {
        app.close();
    }

    // REQ-002 AC-11 (qa) REQ-002 AC-15 (qa)
    @Test
    void catalogue_and_probes_are_public_even_with_a_stale_header() throws Exception {
        for (String auth : new String[] {null, "Bearer garbage", "Bearer " + token("HS256", claims("a", "CUSTOMER", -600), KEY)}) {
            HttpResponse<String> list = call("GET", "/products", auth, null, null);
            assertThat(list.statusCode()).isEqualTo(200);
            assertThat(list.body()).contains("Wireless Headphones", "USB-C Hub");
            assertThat(call("GET", "/products/1", auth, null, null).statusCode()).isEqualTo(200);
        }
        assertThat(call("GET", "/products/999", null, null, null).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/products/999", null, null, null).body()).isEmpty();
        for (String probe : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            assertThat(call("GET", probe, null, null, null).statusCode()).as(probe).isEqualTo(200);
        }
        assertThat(call("GET", "/actuator/env", null, null, null).statusCode()).isIn(401, 404);
        assertThat(call("GET", "/actuator/env", bearer("alice", "CUSTOMER"), null, null).statusCode()).isNotEqualTo(200);
    }

    // REQ-002 AC-12 (qa) REQ-002 AC-4 (qa)
    @Test
    void reserve_is_service_only_and_stock_never_moves_on_denial() throws Exception {
        String body = "{\"qty\":2}";
        expect(call("POST", "/products/1/reserve", null, null, body), 401, UNAUTHORIZED);
        assertThat(call("POST", "/products/1/reserve", null, null, body).headers().firstValue("WWW-Authenticate"))
                .hasValue("Bearer");
        expect(call("POST", "/products/1/reserve", bearer("alice", "CUSTOMER"), null, body), 403, "{\"error\":\"Forbidden\"}");
        expect(call("POST", "/products/1/reserve", bearer("root", "ADMIN"), null, body), 403, "{\"error\":\"Forbidden\"}");
        // a username equal to the service name grants nothing (abuse case)
        expect(call("POST", "/products/1/reserve", bearer("order-service", "CUSTOMER"), null, body), 403,
                "{\"error\":\"Forbidden\"}");
        // a user token wins over a correct service header
        expect(call("POST", "/products/1/reserve", bearer("alice", "CUSTOMER"), SERVICE, body), 403, "{\"error\":\"Forbidden\"}");
        // bad credential variants
        expect(call("POST", "/products/1/reserve", null, "wrong", body), 401, UNAUTHORIZED);
        expect(call("POST", "/products/1/reserve", null, SERVICE + "x", body), 401, UNAUTHORIZED);
        expect(call("POST", "/products/1/reserve", null, KEY, body), 401, UNAUTHORIZED);
        expect(call("POST", "/products/1/reserve", "Bearer " + SERVICE, null, body), 401, UNAUTHORIZED);
        expect(call("POST", "/products/1/reserve", "Bearer garbage", SERVICE, body), 401, UNAUTHORIZED);
        // wrong methods and path variants never reach the reserve
        for (String method : List.of("GET", "PUT", "DELETE", "PATCH")) {
            int status = call(method, "/products/1/reserve", null, SERVICE, body).statusCode();
            assertThat(status).as(method).isIn(401, 403, 404, 405);
        }
        for (String path : List.of("/products/1/reserve/", "/products/1/reserve;x=1", "//products/1/reserve",
                "/products/1%2Freserve", "/PRODUCTS/1/reserve", "/api/products/1/reserve", "/products/1/reserve.json")) {
            HttpResponse<String> r = call("POST", path, null, null, body);
            // the servlet firewall may refuse ";" and "%2F" outright (400); either way reserve is not reached
            assertThat(r.statusCode()).as(path).isIn(400, 401);
            if (r.statusCode() == 401) {
                assertThat(r.body()).as(path).isEqualTo(UNAUTHORIZED);
            }
            int withUser = call("POST", path, bearer("alice", "CUSTOMER"), null, body).statusCode();
            assertThat(withUser).as(path).isIn(400, 403, 404);
        }
        // token in the query string is not a credential
        expect(call("POST", "/products/1/reserve?access_token=" + bearer("alice", "CUSTOMER").substring(7), null, null, body),
                401, UNAUTHORIZED);
        assertThat(stockOf(1)).isEqualTo(25);

        // the service credential alone works
        HttpResponse<String> ok = call("POST", "/products/1/reserve", null, SERVICE, body);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).contains("\"stock\":23");
        assertThat(stockOf(1)).isEqualTo(23);

        // existing behaviour kept
        expect(call("POST", "/products/1/reserve", null, SERVICE, "{\"qty\":100}"), 409,
                "{\"error\":\"only 23 left of Wireless Headphones\"}");
        expect(call("POST", "/products/999/reserve", null, SERVICE, body), 404, "{\"error\":\"product not found\"}");
        assertThat(call("POST", "/products/1/reserve", null, SERVICE, "{").statusCode()).isEqualTo(400);
        assertThat(stockOf(1)).isEqualTo(23);
    }

    // REQ-002 AC-4 (qa)
    @Test
    void every_bad_token_is_401_and_acceptable_ones_get_403_on_reserve() throws Exception {
        long skewOk = -30;
        long now = Instant.now().getEpochSecond();
        List<String> bad = new ArrayList<>();
        bad.add("Bearer");
        bad.add("Bearer not.a.jwt");
        bad.add("Basic YWxpY2U6eA==");
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", 600), "another-key-another-key-another-key-123"));
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", -120), KEY));
        bad.add("Bearer " + encode("{\"alg\":\"none\"}") + "." + encode(claims("alice", "CUSTOMER", 600)) + ".");
        bad.add("Bearer " + token("HS384", claims("alice", "CUSTOMER", 600), KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"]}", KEY));
        bad.add("Bearer " + token("HS256", "{\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\" \",\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", claims("alice", "SUPERUSER", 600), KEY));
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER\",\"SUPERUSER", 600), KEY));
        String good = bearer("alice", "CUSTOMER");
        String[] p = good.substring(7).split("\\.");
        char first = p[2].charAt(0);
        bad.add("Bearer " + p[0] + "." + p[1] + "." + (first == 'A' ? 'B' : 'A') + p[2].substring(1));
        bad.add("Bearer " + p[0] + "." + encode(claims("alice", "ADMIN", 600)) + "." + p[2]);
        for (String auth : bad) {
            HttpResponse<String> r = call("POST", "/products/1/reserve", auth, null, "{\"qty\":1}");
            assertThat(r.statusCode()).as(auth).isEqualTo(401);
            assertThat(r.body()).as(auth).isEqualTo(UNAUTHORIZED);
        }
        assertThat(call("POST", "/products/1/reserve", "Bearer " + token("HS256", "{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + skewOk) + "}", KEY),
                null, "{\"qty\":1}").statusCode()).as("inside the 60 s skew").isEqualTo(403);
        assertThat(stockOf(1)).isEqualTo(25);
    }

    // REQ-002 AC-16 (qa)
    @Test
    void weak_or_missing_configuration_refuses_startup_without_leaking(CapturedOutput output) {
        String shortKey = "short-key-of-31-bytes-abcdefghi";
        for (String[] cfg : new String[][] {{"", SERVICE}, {shortKey, SERVICE}, {"changeme", SERVICE},
                {"x".repeat(40), SERVICE}, {KEY, ""}, {KEY, "short-credential"}, {KEY, KEY}, {KEY, SERVICE + " with space"},
                {KEY, "ä".repeat(40)}}) {
            assertThatThrownBy(() -> boot(cfg[0], cfg[1]).close()).as(cfg[0] + "/" + cfg[1]).isNotNull();
        }
        assertThat(output.getAll()).doesNotContain(shortKey, SERVICE + " with space");
    }

    // REQ-002 SEC-7 (qa)
    @Test
    void secrets_never_reach_the_log(CapturedOutput output) throws Exception {
        String user = bearer("alice", "CUSTOMER");
        call("POST", "/products/1/reserve", user, null, "{\"qty\":1}");
        call("POST", "/products/1/reserve", null, "wrong-credential-value", "{\"qty\":1}");
        call("POST", "/products/1/reserve", null, SERVICE, "{\"qty\":1}");
        call("GET", "/products", "Bearer leaked.token.value", null, null);
        assertThat(output.getAll()).doesNotContain(KEY, SERVICE, user.substring(7), "wrong-credential-value", "leaked.token.value");
    }

    private int stockOf(long id) throws Exception {
        String json = call("GET", "/products/" + id, null, null, null).body();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"stock\":(\\d+)").matcher(json);
        assertThat(m.find()).isTrue();
        return Integer.parseInt(m.group(1));
    }

    private static void expect(HttpResponse<String> r, int status, String body) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.body()).isEqualTo(body);
    }

    private HttpResponse<String> call(String method, String path, String authorization, String serviceToken, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        if (serviceToken != null) {
            b.header("X-Service-Token", serviceToken);
        }
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        if (body != null) {
            b.header("Content-Type", "application/json");
        }
        return http.send(b.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static ConfigurableApplicationContext boot(String key, String service) {
        return new SpringApplicationBuilder(ProductServiceApplication.class)
                .initializers(c -> c.getBeanFactory().registerSingleton("qaExcludeTestFakes", new ExcludeTestFakes()))
                .run("--server.port=0", "--jwt.secret=" + key, "--reserve.service-token=" + service);
    }

    static final class ExcludeTestFakes extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getClassMetadata().getClassName().startsWith("com.shopkube.product.support.");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ExcludeTestFakes;
        }

        @Override
        public int hashCode() {
            return ExcludeTestFakes.class.hashCode();
        }
    }

    private static String bearer(String sub, String role) {
        try {
            return "Bearer " + token("HS256", claims(sub, role, 600), KEY);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String claims(String sub, String role, long expiresIn) {
        long now = Instant.now().getEpochSecond();
        return "{\"sub\":\"" + sub + "\",\"roles\":[\"" + role + "\"],\"iat\":" + now + ",\"exp\":" + (now + expiresIn) + "}";
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String token(String alg, String claims, String key) throws Exception {
        String unsigned = encode("{\"alg\":\"" + alg + "\"}") + "." + encode(claims);
        String mac = alg.equals("HS384") ? "HmacSHA384" : "HmacSHA256";
        Mac m = Mac.getInstance(mac);
        m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), mac));
        return unsigned + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(m.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
    }
}
