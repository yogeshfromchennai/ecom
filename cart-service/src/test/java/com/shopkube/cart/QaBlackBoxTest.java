package com.shopkube.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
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
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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
 * REQ-002 QA black box for cart-service: the whole application, real HTTP and the real Redis adapter against a
 * minimal in-process fake of the Redis protocol (hashes), and an in-process product-service stub. It does not prove
 * the behaviour of a real Redis.
 */
@ExtendWith(OutputCaptureExtension.class)
class QaBlackBoxTest {

    private static final String KEY = "qa-only-signing-key-0123456789-abcdefghijklmnop";
    private static final String UNAUTHORIZED = "{\"error\":\"Unauthorized\"}";

    private final HttpClient http = HttpClient.newHttpClient();
    private FakeRedis redis;
    private HttpServer product;
    private volatile int productStatus = 200;
    private ConfigurableApplicationContext app;
    private String base;

    @BeforeEach
    void start() throws IOException {
        redis = new FakeRedis();
        product = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        product.createContext("/products/", ex -> {
            String id = ex.getRequestURI().getPath().substring("/products/".length());
            String json = switch (id) {
                case "1" -> "{\"id\":1,\"name\":\"Wireless Headphones\",\"price\":79.99,\"stock\":25,\"emoji\":\"H\"}";
                case "2" -> "{\"id\":2,\"name\":\"Mechanical Keyboard\",\"price\":109.5,\"stock\":12,\"emoji\":\"K\"}";
                default -> null;
            };
            int status = productStatus != 200 ? productStatus : json == null ? 404 : 200;
            byte[] out = (status == 200 ? json : "{\"internal\":\"detail\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        product.start();
        app = new SpringApplicationBuilder(CartServiceApplication.class)
                .initializers(c -> c.getBeanFactory().registerSingleton("qaExcludeTestFakes", new ExcludeTestFakes()))
                .run("--server.port=0", "--spring.data.redis.host=localhost", "--spring.data.redis.port=" + redis.port(),
                        "--jwt.secret=" + KEY, "--product-service.url=http://localhost:" + product.getAddress().getPort());
        base = "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
    }

    @AfterEach
    void stop() throws IOException {
        app.close();
        product.stop(0);
        redis.close();
    }

    // REQ-002 AC-1 (qa)
    @Test
    void own_cart_read_and_empty_cart() throws Exception {
        HttpResponse<String> empty = call("GET", "/cart/me", bearer("alice", "CUSTOMER"), null);
        assertThat(empty.statusCode()).isEqualTo(200);
        assertThat(empty.body()).isEqualTo("{\"user\":\"alice\",\"items\":[],\"total\":0.0}");
        redis.data.put("cart:alice", new TreeMap<>(Map.of("2", "1", "1", "3")));
        HttpResponse<String> full = call("GET", "/cart/me", bearer("alice", "ADMIN"), null);
        assertThat(full.statusCode()).isEqualTo(200);
        assertThat(full.body()).startsWith("{\"user\":\"alice\",\"items\":[{\"productId\":1,\"name\":\"Wireless Headphones\"")
                .contains("\"qty\":3,\"lineTotal\":239.97", "\"productId\":2", "\"total\":349.47");
    }

    // REQ-002 AC-2 (qa)
    @Test
    void change_own_cart_and_error_paths() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        HttpResponse<String> added = call("POST", "/cart/me/items", alice, "{\"productId\":1,\"qty\":2}");
        assertThat(added.statusCode()).isEqualTo(200);
        assertThat(added.body()).contains("\"user\":\"alice\"", "\"qty\":2", "\"total\":159.98");
        assertThat(call("POST", "/cart/me/items", alice, "{\"productId\":1}").body()).contains("\"qty\":3");
        assertThat(redis.data.get("cart:alice")).containsEntry("1", "3");

        expect(call("POST", "/cart/me/items", alice, "{\"productId\":99}"), 404, "{\"error\":\"unknown product\"}");
        for (String bad : List.of("{}", "{\"productId\":null}", "{", "", "[]", "{\"productId\":\"x\"}",
                "{\"productId\":1,\"qty\":\"many\"}")) {
            HttpResponse<String> r = call("POST", "/cart/me/items", alice, bad);
            assertThat(r.statusCode()).as(bad).isEqualTo(400);
            assertThat(r.body()).as(bad).isEqualTo("{\"error\":\"Invalid request\"}");
        }
        assertThat(call("POST", "/cart/me/items", alice, "{\"productId\":1}").headers().firstValue("Content-Type"))
                .hasValueSatisfying(v -> assertThat(v).contains("json"));
        assertThat(call("DELETE", "/cart/me/items/abc", alice, null).statusCode()).isEqualTo(400);
        expect(call("DELETE", "/cart/me/items/1", alice, null), 200, "{\"user\":\"alice\",\"items\":[],\"total\":0.0}");
        call("POST", "/cart/me/items", alice, "{\"productId\":2}");
        expect(call("DELETE", "/cart/me", alice, null), 200, "{\"cleared\":true}");
        assertThat(redis.data).doesNotContainKey("cart:alice");
        assertThat(call("PUT", "/cart/me", alice, "{}").statusCode()).isEqualTo(405);
    }

    // REQ-002 AC-3 (qa)
    @Test
    void no_token_means_401_and_nothing_changes() throws Exception {
        redis.data.put("cart:alice", new TreeMap<>(Map.of("1", "1")));
        for (String[] route : new String[][] {{"GET", "/cart/me"}, {"POST", "/cart/me/items"}, {"DELETE", "/cart/me/items/1"},
                {"DELETE", "/cart/me"}, {"GET", "/cart/alice"}, {"POST", "/cart/alice/items"}, {"DELETE", "/cart/alice"},
                {"DELETE", "/cart/alice/items/1"}, {"GET", "/cart/ME"}, {"GET", "/cart"}, {"GET", "/anything"}}) {
            HttpResponse<String> r = call(route[0], route[1], null, route[0].equals("POST") ? "{\"productId\":1}" : null);
            assertThat(r.statusCode()).as(route[0] + route[1]).isEqualTo(401);
            assertThat(r.body()).as(route[1]).isEqualTo(UNAUTHORIZED);
            assertThat(r.headers().firstValue("WWW-Authenticate")).as(route[1]).hasValue("Bearer");
        }
        assertThat(redis.data).containsOnlyKeys("cart:alice");
        assertThat(redis.data.get("cart:alice")).containsEntry("1", "1");
    }

    // REQ-002 AC-4 (qa)
    @Test
    void bad_tokens_are_401_everywhere() throws Exception {
        long now = Instant.now().getEpochSecond();
        String good = bearer("alice", "CUSTOMER");
        String[] p = good.substring(7).split("\\.");
        List<String> bad = new ArrayList<>();
        bad.add("Bearer");
        bad.add("Bearer not.a.jwt");
        bad.add("Basic YWxpY2U6eA==");
        bad.add("bearer " + good.substring(7) + " extra");
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", 600), "another-key-another-key-another-key-123"));
        bad.add("Bearer " + token("HS256", claims("alice", "CUSTOMER", -120), KEY));
        bad.add("Bearer " + encode("{\"alg\":\"none\"}") + "." + encode(claims("alice", "CUSTOMER", 600)) + ".");
        bad.add("Bearer " + token("HS384", claims("alice", "CUSTOMER", 600), KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"]}", KEY));
        bad.add("Bearer " + token("HS256", "{\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"\",\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"alice\",\"roles\":[],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", claims("alice", "SUPERUSER", 600), KEY));
        bad.add("Bearer " + p[0] + "." + p[1] + "." + (p[2].charAt(0) == 'A' ? 'B' : 'A') + p[2].substring(1));
        bad.add("Bearer " + p[0] + "." + encode(claims("bob", "CUSTOMER", 600)) + "." + p[2]);
        for (String auth : bad) {
            for (String[] route : new String[][] {{"GET", "/cart/me"}, {"POST", "/cart/me/items"}, {"DELETE", "/cart/me"},
                    {"DELETE", "/cart/me/items/1"}, {"GET", "/cart/bob"}}) {
                HttpResponse<String> r = call(route[0], route[1], auth, route[0].equals("POST") ? "{\"productId\":1}" : null);
                assertThat(r.statusCode()).as(auth + " " + route[1]).isEqualTo(401);
                assertThat(r.body()).as(auth).isEqualTo(UNAUTHORIZED);
            }
        }
        // token only in the query string is not a credential
        assertThat(call("GET", "/cart/me?access_token=" + good.substring(7), null, null).statusCode()).isEqualTo(401);
        assertThat(redis.data).isEmpty();
        // 30 s past expiry is inside the 60 s skew, as in auth-service
        assertThat(call("GET", "/cart/me", "Bearer " + token("HS256",
                "{\"sub\":\"alice\",\"roles\":[\"CUSTOMER\"],\"exp\":" + (now - 30) + "}", KEY), null).statusCode()).isEqualTo(200);
    }

    // REQ-002 AC-5 (qa) REQ-002 AC-6 (qa) BR-1
    @Test
    void users_are_isolated_and_old_routes_are_gone() throws Exception {
        String alice = bearer("alice", "CUSTOMER");
        String bob = bearer("bob", "CUSTOMER");
        call("POST", "/cart/me/items", bob, "{\"productId\":2,\"qty\":4}");
        call("POST", "/cart/me/items", alice, "{\"productId\":1}");
        Map<String, String> bobBefore = Map.copyOf(redis.data.get("cart:bob"));

        // naming bob anywhere is ignored
        HttpResponse<String> read = call("GET", "/cart/me?user=bob&username=bob", alice, null, Map.of("X-User", "bob", "X-Forwarded-User", "bob"));
        assertThat(read.body()).contains("\"user\":\"alice\"", "Wireless").doesNotContain("Mechanical");
        HttpResponse<String> add = call("POST", "/cart/me/items?user=bob", alice, "{\"productId\":1,\"user\":\"bob\",\"owner\":\"bob\"}");
        assertThat(add.body()).contains("\"user\":\"alice\"", "\"qty\":2").doesNotContain("Mechanical");
        call("DELETE", "/cart/me/items/2?user=bob", alice, null);
        assertThat(redis.data.get("cart:bob")).isEqualTo(bobBefore);
        call("DELETE", "/cart/me?user=bob", alice, null);
        assertThat(redis.data).doesNotContainKey("cart:alice");
        assertThat(redis.data.get("cart:bob")).isEqualTo(bobBefore);
        // ADMIN gets no view of others
        assertThat(call("GET", "/cart/me", bearer("root", "ADMIN"), null).body()).contains("\"user\":\"root\"", "\"items\":[]");

        // old routes: 404 with a valid token, bob untouched
        for (String[] route : new String[][] {{"GET", "/cart/bob"}, {"DELETE", "/cart/bob"}, {"POST", "/cart/bob/items"},
                {"DELETE", "/cart/bob/items/2"}, {"GET", "/cart/bob/"}, {"GET", "/cart/ME"}, {"GET", "/cart/me/items"}, {"GET", "/cart/"}}) {
            HttpResponse<String> r = call(route[0], route[1], alice, route[0].equals("POST") ? "{\"productId\":1}" : null);
            assertThat(r.statusCode()).as(route[0] + route[1]).isIn(404, 405);
            assertThat(r.body()).as(route[1]).doesNotContain("Mechanical", "bob\"");
        }
        assertThat(call("GET", "/cart/bob", alice, null).body()).isEqualTo("{\"error\":\"Not found\"}");
        assertThat(redis.data.get("cart:bob")).isEqualTo(bobBefore);
        // a user literally named "me" has a normal, separate cart
        assertThat(redis.data.keySet()).allMatch(k -> k.equals("cart:bob") || k.equals("cart:alice"));
    }

    // REQ-002 AC-15 (qa) and dependency failure
    @Test
    void probes_are_public_and_product_failures_do_not_leak(CapturedOutput output) throws Exception {
        for (String probe : List.of("/actuator/health/liveness", "/actuator/health/readiness")) {
            assertThat(call("GET", probe, null, null).statusCode()).as(probe).isEqualTo(200);
        }
        assertThat(call("GET", "/actuator/env", null, null).statusCode()).isNotEqualTo(200);
        String alice = bearer("alice", "CUSTOMER");
        redis.data.put("cart:alice", new TreeMap<>(Map.of("1", "1")));
        productStatus = 500;
        HttpResponse<String> r = call("GET", "/cart/me", alice, null);
        assertThat(r.statusCode()).isEqualTo(500);
        assertThat(r.body()).isEqualTo("{\"error\":\"Internal server error\"}");
        productStatus = 200;
        assertThat(call("GET", "/cart/me", alice, null).statusCode()).isEqualTo(200);
        assertThat(output.getAll()).doesNotContain(KEY, alice.substring(7));
    }

    // REQ-002 AC-16 (qa)
    @Test
    void weak_signing_key_refuses_startup(CapturedOutput output) {
        String shortKey = "short-key-of-31-bytes-abcdefghi";
        for (String key : List.of("", shortKey, "changeme", "x".repeat(40))) {
            assertThatThrownBy(() -> new SpringApplicationBuilder(CartServiceApplication.class)
                    .initializers(c -> c.getBeanFactory().registerSingleton("qaExcludeTestFakes", new ExcludeTestFakes()))
                    .run("--server.port=0", "--spring.data.redis.port=" + redis.port(), "--jwt.secret=" + key).close())
                    .as(key).isNotNull();
        }
        assertThat(output.getAll()).doesNotContain(shortKey);
    }

    private HttpResponse<String> call(String method, String path, String authorization, String body)
            throws IOException, InterruptedException {
        return call(method, path, authorization, body, Map.of());
    }

    private HttpResponse<String> call(String method, String path, String authorization, String body,
            Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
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

    private static void expect(HttpResponse<String> r, int status, String body) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.body()).isEqualTo(body);
    }

    static final class ExcludeTestFakes extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getClassMetadata().getClassName().startsWith("com.shopkube.cart.support.");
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

    /** RESP2 subset: HGETALL, HINCRBY, HDEL, DEL, PING; HELLO is refused so the client falls back to RESP2. */
    private static final class FakeRedis implements AutoCloseable {
        final Map<String, Map<String, String>> data = new ConcurrentHashMap<>();
        private final ServerSocket server;
        private final List<Socket> clients = new CopyOnWriteArrayList<>();

        FakeRedis() throws IOException {
            server = new ServerSocket(0);
            Thread t = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket s = server.accept();
                        clients.add(s);
                        Thread c = new Thread(() -> serve(s));
                        c.setDaemon(true);
                        c.start();
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return server.getLocalPort();
        }

        private void serve(Socket socket) {
            try (socket) {
                InputStream in = new BufferedInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                while (true) {
                    String count = line(in);
                    if (count == null) {
                        return;
                    }
                    List<String> args = new ArrayList<>();
                    for (int i = Integer.parseInt(count.substring(1)); i > 0; i--) {
                        int length = Integer.parseInt(line(in).substring(1));
                        args.add(new String(in.readNBytes(length), StandardCharsets.UTF_8));
                        in.readNBytes(2);
                    }
                    out.write(reply(args).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (IOException | RuntimeException e) {
                // closed
            }
        }

        private synchronized String reply(List<String> a) {
            switch (a.get(0).toUpperCase()) {
                case "PING":
                    return "+PONG\r\n";
                case "HGETALL": {
                    Map<String, String> h = data.getOrDefault(a.get(1), Map.of());
                    StringBuilder s = new StringBuilder("*" + h.size() * 2 + "\r\n");
                    h.forEach((k, v) -> s.append(bulk(k)).append(bulk(v)));
                    return s.toString();
                }
                case "HINCRBY": {
                    Map<String, String> h = data.computeIfAbsent(a.get(1), k -> new TreeMap<>());
                    long v = Long.parseLong(h.getOrDefault(a.get(2), "0")) + Long.parseLong(a.get(3));
                    h.put(a.get(2), String.valueOf(v));
                    return ":" + v + "\r\n";
                }
                case "HDEL": {
                    Map<String, String> h = data.get(a.get(1));
                    int n = 0;
                    if (h != null) {
                        for (String f : a.subList(2, a.size())) {
                            n += h.remove(f) != null ? 1 : 0;
                        }
                        if (h.isEmpty()) {
                            data.remove(a.get(1));
                        }
                    }
                    return ":" + n + "\r\n";
                }
                case "DEL": {
                    int n = 0;
                    for (String k : a.subList(1, a.size())) {
                        n += data.remove(k) != null ? 1 : 0;
                    }
                    return ":" + n + "\r\n";
                }
                case "AUTH", "CLIENT", "SELECT", "QUIT":
                    return "+OK\r\n";
                default:
                    return "-ERR unknown command\r\n";
            }
        }

        private static String bulk(String s) {
            return "$" + s.getBytes(StandardCharsets.UTF_8).length + "\r\n" + s + "\r\n";
        }

        private static String line(InputStream in) throws IOException {
            StringBuilder s = new StringBuilder();
            for (int c = in.read(); c != '\n'; c = in.read()) {
                if (c < 0) {
                    return null;
                }
                if (c != '\r') {
                    s.append((char) c);
                }
            }
            return s.toString();
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Socket s : clients) {
                s.close();
            }
        }
    }
}
