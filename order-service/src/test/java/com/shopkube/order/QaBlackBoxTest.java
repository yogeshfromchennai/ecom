package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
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
 * REQ-002 QA black box for order-service: the whole application with real HTTP, calling cart-service and
 * product-service stubs that behave like the real ones (cart answers per forwarded token, product only accepts the
 * service credential) and record every request they get.
 */
@ExtendWith(OutputCaptureExtension.class)
class QaBlackBoxTest {

    private static final String KEY = "qa-only-signing-key-0123456789-abcdefghijklmnop";
    private static final String SERVICE = "qa-only-service-credential-9876543210-zyxwvut";
    private static final String UNAUTHORIZED = "{\"error\":\"Unauthorized\"}";

    private final HttpClient http = HttpClient.newHttpClient();
    private Stub cart;
    private Stub product;
    private ConfigurableApplicationContext app;
    private String base;

    // scripted behaviour of the downstream stubs
    private volatile int cartReadStatus = 200;
    private volatile long cartReadDelay = 0;
    private volatile int cartClearStatus = 200;
    private volatile long cartClearDelay = 0;
    private volatile int reserveStatus = 0; // 0 = behave like product-service
    private volatile long reserveDelay = 0;
    private final Map<String, String> carts = new java.util.concurrent.ConcurrentHashMap<>(); // sub -> items json
    private final Map<Long, Integer> stock = new java.util.concurrent.ConcurrentHashMap<>(Map.of(1L, 25, 2L, 12));

    @BeforeEach
    void start() throws Exception {
        cart = new Stub(this::cartHandler);
        product = new Stub(this::productHandler);
        base = boot(KEY, SERVICE);
    }

    private String boot(String key, String service) {
        app = new SpringApplicationBuilder(OrderServiceApplication.class)
                .initializers(c -> c.getBeanFactory().registerSingleton("qaExcludeTestFakes", new ExcludeTestFakes()))
                .run("--server.port=0", "--jwt.secret=" + key, "--reserve.service-token=" + service,
                        "--cart-service.url=" + cart.url(), "--product-service.url=" + product.url());
        return "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
    }

    @AfterEach
    void stop() {
        app.close();
        cart.close();
        product.close();
    }

    // ---- downstream behaviour ----

    private void cartHandler(HttpExchange ex) throws Exception {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        String sub = auth == null ? null : subjectOf(auth);
        boolean delete = ex.getRequestMethod().equals("DELETE");
        long delay = delete ? cartClearDelay : cartReadDelay;
        int forced = delete ? cartClearStatus : cartReadStatus;
        Thread.sleep(delay);
        if (sub == null || forced == 401) {
            reply(ex, 401, "{\"error\":\"Unauthorized\"}");
        } else if (forced != 200) {
            reply(ex, forced, "{\"internal\":\"cart secret detail\"}");
        } else if (delete) {
            carts.remove(sub);
            reply(ex, 200, "{\"cleared\":true}");
        } else {
            String items = carts.getOrDefault(sub, "");
            reply(ex, 200, "{\"user\":\"" + sub + "\",\"items\":[" + items + "],\"total\":" + totalOf(sub) + "}");
        }
    }

    private double totalOf(String sub) {
        double sum = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"lineTotal\":([0-9.]+)")
                .matcher(carts.getOrDefault(sub, ""));
        while (m.find()) {
            sum += Double.parseDouble(m.group(1));
        }
        return sum;
    }

    private void productHandler(HttpExchange ex) throws Exception {
        Thread.sleep(reserveDelay);
        String path = ex.getRequestURI().getPath();
        if (!ex.getRequestMethod().equals("POST") || !path.endsWith("/reserve")) {
            reply(ex, 404, "");
            return;
        }
        if (reserveStatus != 0) {
            reply(ex, reserveStatus, "{\"internal\":\"product secret detail\"}");
            return;
        }
        if (ex.getRequestHeaders().getFirst("Authorization") != null
                || !SERVICE.equals(ex.getRequestHeaders().getFirst("X-Service-Token"))) {
            reply(ex, 401, "{\"error\":\"Unauthorized\"}");
            return;
        }
        long id = Long.parseLong(path.split("/")[2]);
        int qty = Integer.parseInt(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\D", ""));
        Integer left = stock.get(id);
        if (left == null) {
            reply(ex, 404, "{\"error\":\"product not found\"}");
        } else if (qty > left) {
            reply(ex, 409, "{\"error\":\"only " + left + " left of Item " + id + "\"}");
        } else {
            stock.put(id, left - qty);
            reply(ex, 200, "{\"id\":" + id + "}");
        }
    }

    private static String subjectOf(String authorization) {
        try {
            String claims = authorization.substring(authorization.indexOf('.') + 1);
            claims = claims.substring(0, claims.indexOf('.'));
            String json = new String(Base64.getUrlDecoder().decode(claims), StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"sub\":\"([^\"]+)\"").matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void fill(String sub, int productId, int qty) {
        double price = productId == 1 ? 10.0 : 20.0;
        String item = "{\"productId\":" + productId + ",\"name\":\"Item " + productId + "\",\"emoji\":\"E\",\"price\":" + price
                + ",\"qty\":" + qty + ",\"lineTotal\":" + price * qty + "}";
        carts.merge(sub, item, (a, b) -> a + "," + b);
    }

    // ---- tests ----

    // REQ-002 AC-7 (qa) REQ-002 AC-8 (qa) BR-1 SEC-5
    @Test
    void checkout_uses_the_token_user_forwards_only_the_right_credentials_and_lists_newest_first() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        String bob = bearer("bob", "ADMIN");
        fill("alice", 1, 2);
        fill("bob", 2, 1);

        HttpResponse<String> r = call("POST", "/orders/me/checkout?user=bob", alice, "{\"user\":\"bob\",\"username\":\"bob\"}",
                Map.of("X-User", "bob"));
        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(r.body()).contains("\"user\":\"alice\"", "\"status\":\"CONFIRMED\"", "\"orderId\":1001",
                "\"productId\":1", "\"qty\":2", "\"createdAt\":\"", "\"servedBy\":\"").doesNotContain("bob");
        assertThat(stock).containsEntry(1L, 23).containsEntry(2L, 12);
        assertThat(carts).doesNotContainKey("alice").containsKey("bob");

        // header isolation: cart saw the shopper's own header; product saw only the service credential
        assertThat(cart.received).extracting(x -> x.method + " " + x.path).containsExactly("GET /cart/me", "DELETE /cart/me");
        assertThat(cart.received).allSatisfy(x -> {
            assertThat(x.headers.get("authorization")).isEqualTo(alice);
            assertThat(x.headers).doesNotContainKey("x-service-token");
        });
        assertThat(product.received).hasSize(1);
        assertThat(product.received.get(0).headers).doesNotContainKey("authorization")
                .containsEntry("x-service-token", SERVICE);
        assertThat(product.received.get(0).path).isEqualTo("/products/1/reserve");

        // bob (ADMIN) places two orders; alice sees only hers, bob newest first
        assertThat(call("POST", "/orders/me/checkout", bob, null).body()).contains("\"orderId\":1002", "\"user\":\"bob\"");
        fill("bob", 1, 1);
        assertThat(call("POST", "/orders/me/checkout", bob, null).body()).contains("\"orderId\":1003");
        HttpResponse<String> mine = call("GET", "/orders/me?user=bob", alice, null);
        assertThat(mine.statusCode()).isEqualTo(200);
        assertThat(mine.body()).contains("\"orderId\":1001", "\"user\":\"alice\"").doesNotContain("bob", "1002", "1003");
        String bobs = call("GET", "/orders/me", bob, null).body();
        assertThat(bobs.indexOf("1003")).isPositive().isLessThan(bobs.indexOf("1002"));
        assertThat(bobs).doesNotContain("alice");
        assertThat(call("GET", "/orders/me", bearer("carol", "CUSTOMER"), null).body()).isEqualTo("[]");
    }

    // REQ-002 AC-6 (qa)
    @Test
    void old_user_routes_are_404_and_do_not_act() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        fill("bob", 1, 1);
        for (String[] route : new String[][] {{"GET", "/orders/bob"}, {"POST", "/orders/bob/checkout"}, {"GET", "/orders/bob/"},
                {"GET", "/orders"}, {"POST", "/orders/ME/checkout"}, {"DELETE", "/orders/me"}}) {
            HttpResponse<String> r = call(route[0], route[1], alice, route[0].equals("POST") ? "{}" : null);
            assertThat(r.statusCode()).as(route[0] + route[1]).isIn(404, 405);
            assertThat(r.body()).as(route[1]).doesNotContain("bob\"");
        }
        assertThat(call("GET", "/orders/bob", alice, null).body()).isEqualTo("{\"error\":\"Not found\"}");
        assertThat(cart.received).isEmpty();
        assertThat(product.received).isEmpty();
        assertThat(stock).containsEntry(1L, 25);
    }

    // REQ-002 AC-3 (qa) REQ-002 AC-4 (qa)
    @Test
    void missing_and_bad_tokens_are_401_and_reach_no_downstream() throws Exception {
        long now = Instant.now().getEpochSecond();
        String good = bearer("alice", "CUSTOMER");
        String[] p = good.substring(7).split("\\.");
        List<String> bad = new ArrayList<>();
        bad.add(null);
        bad.add("Bearer");
        bad.add("Bearer not.a.jwt");
        bad.add("Basic YWxpY2U6eA==");
        bad.add("Bearer " + SERVICE);
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", 600), "another-key-another-key-another-key-123"));
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", -120), KEY));
        bad.add("Bearer " + encode("{\"alg\":\"none\"}") + "." + encode(claims("alice", "CUSTOMER", 600)) + ".");
        bad.add("Bearer " + token("HS384", claims("alice", "CUSTOMER", 600), KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"]}", KEY));
        bad.add("Bearer " + token("HS256", "{\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", claims("alice", "ORDER_SERVICE", 600), KEY));
        bad.add("Bearer " + p[0] + "." + p[1] + "." + (p[2].charAt(0) == 'A' ? 'B' : 'A') + p[2].substring(1));
        bad.add("Bearer " + p[0] + "." + encode(claims("bob", "CUSTOMER", 600)) + "." + p[2]);
        fill("alice", 1, 1);
        for (String auth : bad) {
            for (String[] route : new String[][] {{"GET", "/orders/me"}, {"POST", "/orders/me/checkout"},
                    {"GET", "/orders/bob"}, {"POST", "/orders/bob/checkout"}}) {
                HttpResponse<String> r = call(route[0], route[1], auth, null);
                assertThat(r.statusCode()).as(auth + " " + route[1]).isEqualTo(401);
                assertThat(r.body()).as(String.valueOf(auth)).isEqualTo(UNAUTHORIZED);
                assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
            }
        }
        assertThat(call("GET", "/orders/me?access_token=" + good.substring(7), null, null).statusCode()).isEqualTo(401);
        assertThat(cart.received).isEmpty();
        assertThat(product.received).isEmpty();
        assertThat(stock).containsEntry(1L, 25);
        assertThat(carts).containsKey("alice");
    }

    // REQ-002 AC-9 (qa)
    @Test
    void empty_cart_is_400_and_reserves_nothing() throws Exception {
        HttpResponse<String> r = call("POST", "/orders/me/checkout", bearer("alice", "CUSTOMER"), null);
        expect(r, 400, "{\"error\":\"cart is empty\"}");
        assertThat(product.received).isEmpty();
        assertThat(call("GET", "/orders/me", bearer("alice", "CUSTOMER"), null).body()).isEqualTo("[]");
    }

    // REQ-002 AC-10 (qa) and K1 (known: earlier lines stay reserved)
    @Test
    void insufficient_stock_is_409_with_downstream_message_no_order_cart_kept() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        fill("alice", 1, 100);
        expect(call("POST", "/orders/me/checkout", alice, null), 409, "{\"error\":\"only 25 left of Item 1\"}");
        assertThat(carts).containsKey("alice");
        assertThat(cart.received).extracting(x -> x.method).containsExactly("GET");
        assertThat(call("GET", "/orders/me", alice, null).body()).isEqualTo("[]");
        assertThat(stock).containsEntry(1L, 25);
        // unknown product: downstream 404 message relayed
        carts.clear();
        fill("alice", 7, 1);
        expect(call("POST", "/orders/me/checkout", alice, null), 404, "{\"error\":\"product not found\"}");
        assertThat(call("GET", "/orders/me", alice, null).body()).isEqualTo("[]");
    }

    // REQ-002 AC-13 (qa) REQ-002 AC-18 (qa)
    @Test
    void reserve_failures_are_502_without_leaking_or_retrying() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        fill("alice", 1, 1);
        for (int status : new int[] {401, 403}) {
            reserveStatus = status;
            HttpResponse<String> r = call("POST", "/orders/me/checkout", alice, null);
            expect(r, 502, "{\"error\":\"reservation failed\"}");
            assertThat(r.headers().firstValue("WWW-Authenticate")).isEmpty();
        }
        reserveStatus = 500;
        expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"reservation failed\"}");
        reserveStatus = 302;
        expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"reservation failed\"}");
        int before = product.received.size();
        reserveStatus = 0;
        reserveDelay = 3500;
        long begin = System.nanoTime();
        expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"reservation failed\"}");
        long ms = (System.nanoTime() - begin) / 1_000_000;
        assertThat(ms).isBetween(1_800L, 3_400L);
        Thread.sleep(2500); // a resend would show up by now
        assertThat(product.received.size() - before).isEqualTo(1);
        assertThat(carts).containsKey("alice");
        assertThat(call("GET", "/orders/me", alice, null).body()).isEqualTo("[]");
        // the slow stub still applied the single reserve after the caller gave up (K1, accepted): never more than one
        assertThat(stock.get(1L)).isGreaterThanOrEqualTo(24);
    }

    // REQ-002 AC-14 (qa) REQ-002 AC-18 (qa)
    @Test
    void cart_failures_map_to_401_or_502() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        fill("alice", 1, 1);
        cartReadStatus = 401;
        HttpResponse<String> r = call("POST", "/orders/me/checkout", alice, null);
        expect(r, 401, UNAUTHORIZED);
        assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        assertThat(product.received).isEmpty();
        for (int status : new int[] {403, 404, 500, 503, 302}) {
            cartReadStatus = status;
            expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"cart unavailable\"}");
        }
        cartReadStatus = 200;
        cartReadDelay = 3500;
        long begin = System.nanoTime();
        expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"cart unavailable\"}");
        assertThat((System.nanoTime() - begin) / 1_000_000).isBetween(1_800L, 3_400L);
        assertThat(product.received).isEmpty();
        assertThat(carts).containsKey("alice");
        // connection refused
        cartReadDelay = 0;
        cart.close();
        expect(call("POST", "/orders/me/checkout", alice, null), 502, "{\"error\":\"cart unavailable\"}");
        assertThat(call("GET", "/orders/me", alice, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(200);
    }

    // REQ-002 AC-19 (qa) SEC-7
    @Test
    void failed_cart_clear_still_gives_201_and_is_logged_without_secrets(CapturedOutput output) throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        int n = 0;
        for (int status : new int[] {500, 401, 302}) {
            carts.clear();
            fill("alice", 1, 1);
            cartClearStatus = status;
            HttpResponse<String> r = call("POST", "/orders/me/checkout", alice, null);
            assertThat(r.statusCode()).as("clear " + status).isEqualTo(201);
            assertThat(r.body()).contains("\"status\":\"CONFIRMED\"", "\"orderId\":" + (1001 + n++));
        }
        carts.clear();
        fill("alice", 1, 1);
        cartClearStatus = 200;
        cartClearDelay = 3500;
        assertThat(call("POST", "/orders/me/checkout", alice, null).statusCode()).isEqualTo(201);
        assertThat(call("GET", "/orders/me", alice, null).body()).contains("1001", "1002", "1003", "1004");
        String log = output.getAll();
        assertThat(log).contains("\"event\":\"cart_clear_failed\"", "\"event\":\"checkout\"")
                .doesNotContain(alice.substring(7), KEY, SERVICE, "cart secret detail", "alice");
        assertThat(log.split("cart_clear_failed", -1).length - 1).isEqualTo(4);
    }

    // REQ-002 AC-15 (qa)
    @Test
    void probes_are_public_and_nothing_else_is_exposed() throws Exception {
        for (String probe : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            assertThat(call("GET", probe, null, null).statusCode()).as(probe).isEqualTo(200);
        }
        assertThat(call("GET", "/actuator/env", null, null).statusCode()).isIn(401, 404);
        assertThat(call("GET", "/actuator/env", bearer("alice", "CUSTOMER"), null).statusCode()).isNotEqualTo(200);
        assertThat(call("GET", "/nothing", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/nothing", bearer("alice", "CUSTOMER"), null).body()).isEqualTo("{\"error\":\"Not found\"}");
    }

    // REQ-002 AC-16 (qa)
    @Test
    void weak_or_missing_configuration_refuses_startup_without_leaking(CapturedOutput output) {
        String shortKey = "short-key-of-31-bytes-abcdefghi";
        for (String[] cfg : new String[][] {{"", SERVICE}, {shortKey, SERVICE}, {"changeme", SERVICE},
                {"x".repeat(40), SERVICE}, {KEY, ""}, {KEY, "short-credential"}, {KEY, KEY}, {KEY, SERVICE + " with space"}}) {
            assertThatThrownBy(() -> boot(cfg[0], cfg[1])).as(cfg[0] + "/" + cfg[1]).isNotNull();
        }
        assertThat(output.getAll()).doesNotContain(shortKey, SERVICE + " with space");
    }

    // ---- helpers ----

    private static void expect(HttpResponse<String> r, int status, String body) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.body()).isEqualTo(body);
    }

    private HttpResponse<String> call(String method, String path, String authorization, String body)
            throws IOException, InterruptedException {
        return call(method, path, authorization, body, Map.of());
    }

    private HttpResponse<String> call(String method, String path, String authorization, String body,
            Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(20));
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        headers.forEach(b::header);
        if (body != null) {
            b.header("Content-Type", "application/json");
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        if (status == 302) {
            ex.getResponseHeaders().set("Location", "http://localhost:1/elsewhere");
        }
        ex.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            ex.getResponseBody().write(out);
        }
        ex.close();
    }

    private interface Handler {
        void handle(HttpExchange ex) throws Exception;
    }

    private record Received(String method, String path, Map<String, String> headers) {}

    private static final class Stub implements AutoCloseable {
        final List<Received> received = new CopyOnWriteArrayList<>();
        private final HttpServer server;

        Stub(Handler handler) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", ex -> {
                Map<String, String> headers = new java.util.HashMap<>();
                ex.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
                received.add(new Received(ex.getRequestMethod(), ex.getRequestURI().getPath(), headers));
                try {
                    handler.handle(ex);
                } catch (Exception e) {
                    // caller timed out or stub bug: close without answering
                    ex.close();
                }
            });
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r);
                t.setDaemon(true);
                return t;
            }));
            server.start();
        }

        String url() {
            return "http://localhost:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    static final class ExcludeTestFakes extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getClassMetadata().getClassName().startsWith("com.shopkube.order.support.");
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

    private static String bearer(String sub, String role) throws Exception {
        return "Bearer " + token("HS256", claims(sub, role, 600), KEY);
    }

    private static String claims(String sub, String role, long expiresIn) {
        long now = Instant.now().getEpochSecond();
        return "{\"sub\":\"" + sub + "\",\"roles\":[\"" + role + "\"],\"iat\":" + (now - 1) + ",\"exp\":" + (now + expiresIn) + "}";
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
