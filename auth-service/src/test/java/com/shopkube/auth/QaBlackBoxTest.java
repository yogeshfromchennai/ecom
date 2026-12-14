package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 * REQ-001 QA black box: the whole application, real HTTP and the real Redis adapter, against a minimal in-process
 * fake of the Redis protocol (GET, SET NX, AUTH). It does not prove behaviour of a real Redis (durability, AOF).
 */
@ExtendWith(OutputCaptureExtension.class)
class QaBlackBoxTest {

    private static final String KEY = "qa-only-signing-key-0123456789-abcdefghijklmnop";
    private static final String ADMIN_PASSWORD = "Adm1nQaPassw0rd";
    private static final String BAD_USERNAME = "Username must be 3-32 characters: letters, digits, . _ -";
    private static final String BAD_PASSWORD = "Password must be 8-72 characters and contain a letter and a digit";

    private final HttpClient http = HttpClient.newHttpClient();
    private FakeRedis redis;
    private ConfigurableApplicationContext app;
    private String base;

    @BeforeEach
    void start() throws IOException {
        redis = new FakeRedis(0, new ConcurrentHashMap<>());
        app = boot(redis.port(), KEY, "qaadmin", ADMIN_PASSWORD);
        base = baseOf(app);
    }

    @AfterEach
    void stop() throws IOException {
        app.close();
        redis.close();
    }

    // REQ-001 AC-1 (qa) REQ-001 AC-3 (qa) REQ-001 AC-9 (qa)
    @Test
    void register_duplicate_and_stored_hash() {
        HttpResponse<String> r = register("{\"username\":\"Alice\",\"password\":\"Passw0rdX\",\"roles\":[\"ADMIN\"]}");
        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(r.body()).isEqualTo("{\"username\":\"alice\",\"roles\":[\"CUSTOMER\"]}");
        assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));

        String stored = redis.data.get("auth:user:alice");
        for (String name : List.of("alice", "ALICE")) {
            expect(register(creds(name, "Other1234")), 409, "Username already taken");
        }
        assertThat(redis.data.get("auth:user:alice")).isEqualTo(stored);
        assertThat(login("alice", "Passw0rdX").statusCode()).isEqualTo(200);

        register(creds("twin", "Passw0rdX"));
        String a = hashOf("alice");
        String b = hashOf("twin");
        assertThat(a).matches("\\$2[aby]\\$1[0-2]\\$.{53}").isNotEqualTo(b);
        assertThat(b).matches("\\$2[aby]\\$1[0-2]\\$.{53}");
        assertThat(redis.data.values()).noneMatch(v -> v.contains("Passw0rdX"));
    }

    // REQ-001 AC-4 (qa) REQ-001 AC-5 (qa)
    @Test
    void rejects_invalid_input_and_creates_nothing() {
        int before = redis.data.size();
        for (String p : List.of("Pass1", "Passw0r", "allletters", "12345678", "a1" + "x".repeat(71),
                "a1" + "é".repeat(36), "")) {
            expect(register(creds("carol", p)), 400, BAD_PASSWORD);
        }
        expect(register("{\"username\":\"carol\"}"), 400, BAD_PASSWORD);
        expect(register("{\"username\":\"carol\",\"password\":null}"), 400, BAD_PASSWORD);
        for (String u : List.of("", "   ", "ab", "u".repeat(33), "bad name", "a:b", "a*b", "a\\nb", "abc ", "ab\\u0000",
                "jos\\u00e9")) {
            expect(register(creds(u, "Passw0rdX")), 400, BAD_USERNAME);
        }
        expect(register("{\"password\":\"Passw0rdX\"}"), 400, BAD_USERNAME);
        for (String body : List.of("", "{", "null", "[]", "\"x\"", "{\"username\":12345,\"password\":\"Passw0rdX\"}",
                "{\"username\":\"carol\",\"password\":[\"Passw0rdX\"]}")) {
            expect(register(body), 400, "Invalid request");
        }
        assertThat(redis.data).hasSize(before);

        assertThat(register(creds("abc", "Passw0r1")).statusCode()).isEqualTo(201);
        assertThat(register(creds("u".repeat(32), "a1" + "x".repeat(70))).statusCode()).isEqualTo(201);
        assertThat(register(creds("A.b_c-9", "Passw0rdX")).statusCode()).isEqualTo(201);
    }

    // REQ-001 AC-2 (qa) REQ-001 AC-10 (qa)
    @Test
    void register_login_me() throws Exception {
        register(creds("dave", "Passw0rdX"));
        long now = Instant.now().getEpochSecond();
        HttpResponse<String> r = login("DAVE", "Passw0rdX");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"roles\":[\"CUSTOMER\"]");
        assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));

        String token = field(r.body(), "token");
        String[] parts = token.split("\\.");
        assertThat(parts[2]).isEqualTo(sign(parts[0] + "." + parts[1], KEY));
        String header = decode(parts[0]);
        String claims = decode(parts[1]);
        assertThat(header).contains("\"alg\":\"HS256\"");
        assertThat(claims).contains("\"sub\":\"dave\"", "\"roles\":[\"CUSTOMER\"]").doesNotContain("$2", "Passw0rdX");
        long exp = number(claims, "exp");
        assertThat(exp - number(claims, "iat")).isEqualTo(3600);
        assertThat(exp).isBetween(now + 3590, now + 3610);
        assertThat(Instant.parse(field(r.body(), "expiresAt")).getEpochSecond()).isEqualTo(exp);

        HttpResponse<String> me = me("Bearer " + token);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).isEqualTo("{\"username\":\"dave\",\"roles\":[\"CUSTOMER\"]}");
    }

    // REQ-001 AC-6 (qa) REQ-001 AC-7 (qa)
    @Test
    void login_failures_are_identical() {
        register(creds("erin", "Passw0rdX"));
        String longPassword = "a1" + "x".repeat(70);
        register(creds("longpw", longPassword));
        HttpResponse<String> wrong = login("erin", "Wrong1234");
        expect(wrong, 401, "Invalid username or password");
        for (HttpResponse<String> other : List.of(login("nobody", "Wrong1234"), login("no body!", "Passw0rdX"),
                login("x", "Passw0rdX"), login("erin", ""), login("erin", "Passw0rdX "),
                login("longpw", longPassword + "extra"))) {
            assertThat(other.statusCode()).isEqualTo(401);
            assertThat(other.body()).isEqualTo(wrong.body());
        }
        for (String body : List.of("", "{", "{\"username\":\"erin\"}", "{\"password\":\"Passw0rdX\"}")) {
            expect(post("/auth/login", body, "application/json"), 400, "Invalid request");
        }
    }

    // REQ-001 AC-11 (qa)
    @Test
    void bad_tokens_are_rejected() throws Exception {
        register(creds("frank", "Passw0rdX"));
        String good = field(login("frank", "Passw0rdX").body(), "token");
        String[] p = good.split("\\.");
        long now = Instant.now().getEpochSecond();
        String claims = "{\"sub\":\"frank\",\"roles\":[\"CUSTOMER\"],\"iat\":%d,\"exp\":%d}";

        List<String> bad = new ArrayList<>();
        bad.add(null);
        bad.add("Bearer");
        bad.add("Bearer not.a.jwt");
        bad.add("Basic ZnJhbms6eA==");
        bad.add("Bearer " + token("HS256", claims.formatted(now, now + 600), "another-key-another-key-another-key-123"));
        bad.add("Bearer " + token("HS256", claims.formatted(now - 7200, now - 120), KEY));
        bad.add("Bearer " + encode("{\"alg\":\"none\"}") + "." + p[1] + ".");
        bad.add("Bearer " + p[0] + "." + encode(claims.formatted(now, now + 600).replace("CUSTOMER", "ADMIN")) + "." + p[2]);
        bad.add("Bearer " + token("HS256", "{\"sub\":\"frank\",\"roles\":[\"CUSTOMER\"]}", KEY));
        bad.add("Bearer " + token("HS256", "{\"roles\":[\"CUSTOMER\"],\"exp\":" + (now + 600) + "}", KEY));
        bad.add("Bearer " + token("HS256", "{\"sub\":\"frank\",\"exp\":" + (now + 600) + "}", KEY));
        for (String authorization : bad) {
            HttpResponse<String> r = me(authorization);
            assertThat(r.statusCode()).as(String.valueOf(authorization)).isEqualTo(401);
            assertThat(r.body()).isEqualTo(error("Unauthorized"));
            assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        }
        assertThat(send(HttpRequest.newBuilder(uri("/auth/me?access_token=" + good))).statusCode()).isEqualTo(401);
    }

    // REQ-001 AC-8 (qa)
    @Test
    void passwords_hashes_and_tokens_never_exposed(CapturedOutput output) {
        String password = "S3cretQaValue";
        List<String> bodies = new ArrayList<>();
        bodies.add(register(creds("gina", password)).body());
        HttpResponse<String> ok = login("gina", password);
        String token = field(ok.body(), "token");
        bodies.add(login("gina", password + "x").body());
        bodies.add(register(creds("gina", password)).body());
        bodies.add(register("{\"username\":\"gina\",\"password\":\"" + password + "\",").body());
        bodies.add(me("Bearer " + token + "x").body());
        me("Bearer " + token);

        assertThat(bodies).allSatisfy(b -> assertThat(b).doesNotContain(password, "$2"));
        assertThat(ok.body()).doesNotContain(password, "$2");
        assertThat(output.getAll()).contains("\"event\":\"register\"", "\"event\":\"login\"")
                .doesNotContain(password, hashOf("gina"), token, KEY, ADMIN_PASSWORD);
    }

    // REQ-001 AC-12 (qa) REQ-001 AC-15 (qa)
    @Test
    void admin_and_users_survive_a_service_restart() {
        register(creds("heidi", "Passw0rdX"));
        String admin = redis.data.get("auth:user:qaadmin");
        assertThat(admin).contains("ADMIN");
        assertThat(login("qaadmin", ADMIN_PASSWORD).body()).contains("\"roles\":[\"ADMIN\"]");
        expect(register(creds("QaAdmin", "Passw0rdX")), 409, "Username already taken");

        app.close();
        app = boot(redis.port(), KEY, "qaadmin", "Changed1Password");
        base = baseOf(app);

        assertThat(redis.data.get("auth:user:qaadmin")).isEqualTo(admin);
        assertThat(redis.data.values().stream().filter(v -> v.contains("ADMIN"))).hasSize(1);
        assertThat(login("qaadmin", ADMIN_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(login("heidi", "Passw0rdX").statusCode()).isEqualTo(200);
    }

    // REQ-001 AC-18 (qa)
    @Test
    void concurrent_duplicate_register_gives_one_201() {
        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            calls.add(http.sendAsync(json("/auth/register", creds("bob", "Passw0rdX"), "application/json").build(),
                    HttpResponse.BodyHandlers.ofString()));
        }
        List<Integer> codes = calls.stream().map(c -> c.join().statusCode()).sorted().toList();
        assertThat(codes.get(0)).isEqualTo(201);
        assertThat(codes.subList(1, 20)).containsOnly(409);
    }

    @Test
    void redis_stall_and_outage_give_503_then_recover() throws IOException {
        register(creds("ivan", "Passw0rdX"));
        String token = field(login("ivan", "Passw0rdX").body(), "token");

        redis.stalled = true;
        long begin = System.nanoTime();
        expect(login("ivan", "Passw0rdX"), 503, "Service unavailable");
        assertThat((System.nanoTime() - begin) / 1_000_000).isBetween(1_500L, 4_000L);
        expect(register(creds("judy", "Passw0rdX")), 503, "Service unavailable");
        redis.stalled = false;

        int port = redis.port();
        Map<String, String> data = redis.data;
        redis.close();
        expect(login("ivan", "Passw0rdX"), 503, "Service unavailable");
        expect(register(creds("judy", "Passw0rdX")), 503, "Service unavailable");
        assertThat(me("Bearer " + token).statusCode()).isEqualTo(200);
        assertThat(get("/actuator/health/readiness").statusCode()).isEqualTo(200);

        redis = new FakeRedis(port, data);
        int status = 503;
        for (int i = 0; i < 40 && status == 503; i++) {
            status = login("ivan", "Passw0rdX").statusCode();
            if (status == 503) {
                sleep(500);
            }
        }
        assertThat(status).isEqualTo(200);
    }

    @Test
    void http_level_errors_use_the_documented_shape() {
        expect(post("/auth/register", creds("kate", "Passw0rdX"), "text/plain"), 415, "Unsupported media type");
        expect(post("/auth/login", "username=kate", "application/x-www-form-urlencoded"), 415, "Unsupported media type");
        String big = creds("kate", "a1" + "x".repeat(1100));
        expect(register(big), 413, "Request too large");
        expect(send(HttpRequest.newBuilder(uri("/auth/login")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(
                        () -> new ByteArrayInputStream(big.getBytes(StandardCharsets.UTF_8))))), 413,
                "Request too large");
        expect(get("/auth/register"), 405, "Method not allowed");
        expect(post("/auth/me", "{}", "application/json"), 401, "Unauthorized");
        expect(get("/nothing"), 404, "Not found");
        assertThat(get("/actuator/health/liveness").statusCode()).isEqualTo(200);
        assertThat(get("/actuator/env").statusCode()).isNotEqualTo(200);
    }

    // REQ-001 AC-13 (qa) REQ-001 AC-14 (qa)
    @Test
    void startup_configuration_rules(CapturedOutput output) {
        for (String key : List.of("", "short-key-of-31-bytes-abcdefghi")) {
            assertThatThrownBy(() -> boot(redis.port(), key, "", "").close())
                    .hasStackTraceContaining("JWT_SECRET must be set and at least 32 bytes");
        }
        assertThatThrownBy(() -> boot(redis.port(), KEY, "weakadmin", "weak").close()).isNotNull();
        assertThat(output.getAll()).doesNotContain("short-key-of-31-bytes-abcdefghi");

        redis.data.clear();
        for (String[] admin : new String[][] {{"", ""}, {"onlyname", ""}, {"", ADMIN_PASSWORD}}) {
            int from = output.getAll().length();
            boot(redis.port(), KEY, admin[0], admin[1]).close();
            String log = output.getAll().substring(from);
            assertThat(log.lines().filter(l -> l.contains(" WARN "))).hasSize(1);
        }
        assertThat(redis.data).isEmpty();
    }

    // REQ-001 AC-12 AC-14 (defect D1): Redis down at boot, the admin is seeded once it comes back, no restart
    @Test
    void admin_is_seeded_when_redis_recovers_after_boot(CapturedOutput output) throws IOException {
        int port = redis.port();
        Map<String, String> data = redis.data;
        app.close();
        redis.close();
        data.clear();

        int from = output.getAll().length();
        app = boot(port, KEY, "qaadmin", ADMIN_PASSWORD, "--ADMIN_SEED_RETRY_MS=200");
        base = baseOf(app); // the service started although the seed could not run
        assertThat(get("/actuator/health/readiness").statusCode()).isEqualTo(200);
        assertThat(data).isEmpty();

        redis = new FakeRedis(port, data);
        for (int i = 0; i < 100 && !data.containsKey("auth:user:qaadmin"); i++) {
            sleep(100);
        }

        assertThat(data).containsOnlyKeys("auth:user:qaadmin");
        assertThat(login("qaadmin", ADMIN_PASSWORD).body()).contains("\"roles\":[\"ADMIN\"]");
        sleep(600); // several retry periods: a finished seed is not attempted again
        assertThat(output.getAll().substring(from))
                .contains("\"outcome\":\"failed\"}")
                .containsOnlyOnce("\"outcome\":\"created\"}")
                .doesNotContain("\"outcome\":\"skipped\"", ADMIN_PASSWORD, hashOf("qaadmin"));
    }

    // REQ-001 AC-12 (defect D1): a retried seed leaves an existing admin untouched
    @Test
    void retried_seed_does_not_overwrite_an_existing_admin(CapturedOutput output) throws IOException {
        int port = redis.port();
        Map<String, String> data = redis.data;
        String admin = data.get("auth:user:qaadmin");
        app.close();
        redis.close();

        int from = output.getAll().length();
        app = boot(port, KEY, "qaadmin", "Changed1Password", "--ADMIN_SEED_RETRY_MS=200");
        base = baseOf(app);
        redis = new FakeRedis(port, data);
        for (int i = 0; i < 100 && !output.getAll().substring(from).contains("\"outcome\":\"skipped\""); i++) {
            sleep(100);
        }

        assertThat(output.getAll().substring(from)).contains("\"outcome\":\"skipped\"")
                .doesNotContain("Changed1Password");
        assertThat(data).containsOnlyKeys("auth:user:qaadmin").containsEntry("auth:user:qaadmin", admin);
    }

    private static ConfigurableApplicationContext boot(int redisPort, String key, String admin, String password,
            String... extra) {
        List<String> args = new ArrayList<>(List.of("--server.port=0", "--spring.data.redis.host=localhost",
                "--spring.data.redis.port=" + redisPort, "--spring.data.redis.password=", "--auth.jwt.secret=" + key,
                "--auth.admin.username=" + admin, "--auth.admin.password=" + password));
        args.addAll(List.of(extra));
        return new SpringApplicationBuilder(AuthServiceApplication.class)
                // keep test-only @TestConfiguration fakes out of the component scan
                .initializers(c -> c.getBeanFactory().registerSingleton("qaExcludeTestFakes", new ExcludeTestFakes()))
                .run(args.toArray(new String[0]));
    }

    static final class ExcludeTestFakes extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getClassMetadata().getClassName().startsWith("com.shopkube.auth.support.");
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

    private static String baseOf(ConfigurableApplicationContext context) {
        return "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    private URI uri(String path) {
        return URI.create(base + path);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest.Builder json(String path, String body, String type) {
        return HttpRequest.newBuilder(uri(path)).header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private HttpResponse<String> post(String path, String body, String type) {
        return send(json(path, body, type));
    }

    private HttpResponse<String> register(String body) {
        return post("/auth/register", body, "application/json");
    }

    private HttpResponse<String> login(String username, String password) {
        return post("/auth/login", creds(username, password), "application/json");
    }

    private HttpResponse<String> get(String path) {
        return send(HttpRequest.newBuilder(uri(path)));
    }

    private HttpResponse<String> me(String authorization) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/auth/me"));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return send(request);
    }

    private static String creds(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    private static String error(String message) {
        return "{\"error\":\"" + message + "\"}";
    }

    private static void expect(HttpResponse<String> response, int status, String message) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).isEqualTo(error(message));
    }

    private String hashOf(String username) {
        return field(redis.data.get("auth:user:" + username), "passwordHash");
    }

    private static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"([^\"]*)\"").matcher(json);
        assertThat(m.find()).as(name + " in " + json).isTrue();
        return m.group(1);
    }

    private static long number(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":(\\d+)").matcher(json);
        assertThat(m.find()).as(name + " in " + json).isTrue();
        return Long.parseLong(m.group(1));
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }

    private static String sign(String input, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String token(String alg, String claims, String key) throws Exception {
        String unsigned = encode("{\"alg\":\"" + alg + "\"}") + "." + encode(claims);
        return unsigned + "." + sign(unsigned, key);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Just enough RESP2 for the service: GET, SETNX, SET [NX], PING; HELLO is refused so the client uses RESP2. */
    private static final class FakeRedis implements AutoCloseable {
        final Map<String, String> data;
        volatile boolean stalled;
        private final ServerSocket server;
        private final List<Socket> clients = new CopyOnWriteArrayList<>();

        FakeRedis(int port, Map<String, String> data) throws IOException {
            this.data = data;
            this.server = new ServerSocket(port);
            daemon(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket s = server.accept();
                        clients.add(s);
                        daemon(() -> serve(s));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        private static void daemon(Runnable work) {
            Thread t = new Thread(work);
            t.setDaemon(true);
            t.start();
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
                    String command = args.get(0).toUpperCase();
                    if (stalled && (command.equals("GET") || command.startsWith("SET"))) {
                        continue;
                    }
                    out.write(reply(command, args).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (IOException | RuntimeException e) {
                // connection closed by either side
            }
        }

        private String reply(String command, List<String> args) {
            switch (command) {
                case "PING":
                    return "+PONG\r\n";
                case "GET":
                    String value = data.get(args.get(1));
                    return value == null ? "$-1\r\n"
                            : "$" + value.getBytes(StandardCharsets.UTF_8).length + "\r\n" + value + "\r\n";
                case "SETNX":
                    return data.putIfAbsent(args.get(1), args.get(2)) == null ? ":1\r\n" : ":0\r\n";
                case "SET":
                    boolean nx = args.stream().anyMatch("NX"::equalsIgnoreCase);
                    if (nx) {
                        return data.putIfAbsent(args.get(1), args.get(2)) == null ? "+OK\r\n" : "$-1\r\n";
                    }
                    data.put(args.get(1), args.get(2));
                    return "+OK\r\n";
                case "AUTH", "CLIENT", "SELECT", "QUIT":
                    return "+OK\r\n";
                default:
                    return "-ERR unknown command\r\n";
            }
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
