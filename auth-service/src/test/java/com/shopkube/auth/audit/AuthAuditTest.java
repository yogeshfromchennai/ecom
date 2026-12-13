package com.shopkube.auth.audit;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.support.LogCapture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.MDC;

/** Audit lines, username hash and counters (lld.md Test design: SEC-8). */
class AuthAuditTest {

    private static final String SECRET = "unit-test-only-signing-value-0123456789-abcdefgh";
    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AuthAudit audit = audit(SECRET);

    private AuthAudit audit(String secret) {
        AuthProperties properties = new AuthProperties(new AuthProperties.Jwt(secret, 3600), 10, null);
        return new AuthAudit(properties, Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    @Test
    void usernameHash_is_truncated_hmac_with_derived_key() throws Exception { // REQ-001 SEC-8
        byte[] derived = hmac(SECRET.getBytes(StandardCharsets.UTF_8), "audit-v1");
        String expected = HexFormat.of().formatHex(hmac(derived, "alice")).substring(0, 12);

        String actual = hashFor(audit, "alice");

        byte[] sha = MessageDigest.getInstance("SHA-256").digest("alice".getBytes(StandardCharsets.UTF_8));
        assertThat(actual).isEqualTo(expected).isNotEqualTo(HexFormat.of().formatHex(sha).substring(0, 12));
    }

    @Test
    void usernameHash_ignores_case_and_changes_with_the_secret() { // REQ-001 SEC-8
        assertThat(hashFor(audit, "ALICE")).isEqualTo(hashFor(audit, "alice"));
        assertThat(hashFor(audit("another-" + SECRET), "alice")).isNotEqualTo(hashFor(audit, "alice"));
    }

    @Test
    void register_line_has_the_specified_fields_and_no_username() { // REQ-001 OPS-7
        MDC.put(AuthAudit.REQUEST_ID_KEY, "req-1");
        try {
            ILoggingEvent event = only(a -> a.registerSucceeded("zebra.user77"));

            JsonNode line = parse(event);
            assertThat(line.fieldNames()).toIterable()
                    .containsExactly("timestamp", "event", "outcome", "usernameHash", "requestId");
            assertThat(line.get("timestamp").asText()).isEqualTo("2026-01-02T03:04:05Z");
            assertThat(line.get("requestId").asText()).isEqualTo("req-1");
            assertThat(event.getFormattedMessage()).doesNotContain("zebra.user77");
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
        } finally {
            MDC.remove(AuthAudit.REQUEST_ID_KEY);
        }
    }

    @Test
    void missing_username_and_request_id_are_omitted() { // REQ-001 OPS-7
        JsonNode line = parse(only(a -> a.registerRejected(null)));

        assertThat(line.fieldNames()).toIterable().containsExactly("timestamp", "event", "outcome");
    }

    @Test
    void failures_are_warnings_with_their_event_and_outcome() { // REQ-001 OPS-7
        assertFailure(a -> a.registerConflict("alice"), "register", "conflict");
        assertFailure(a -> a.registerRejected("a b"), "register", "rejected");
        assertFailure(a -> a.loginFailed("alice"), "login", "failure");
    }

    @Test
    void me_rejected_and_startup_refused_carry_no_outcome() { // REQ-001 OPS-7
        assertThat(parse(only(AuthAudit::meRejected)).get("event").asText()).isEqualTo("me_rejected");

        JsonNode refused = parse(only(AuthAudit::startupRefused));
        assertThat(refused.fieldNames()).toIterable().containsExactly("timestamp", "event");
    }

    @ParameterizedTest
    @EnumSource(AuthAudit.AdminSeed.class)
    void admin_seed_logs_the_outcome_at_the_right_level(AuthAudit.AdminSeed outcome) { // REQ-001 OPS-7
        ILoggingEvent event = only(a -> a.adminSeed(outcome));

        assertThat(parse(event).get("outcome").asText()).isEqualToIgnoringCase(outcome.name());
        boolean normal = outcome == AuthAudit.AdminSeed.CREATED || outcome == AuthAudit.AdminSeed.SKIPPED;
        assertThat(event.getLevel()).isEqualTo(normal ? Level.INFO : Level.WARN);
    }

    @Test
    void store_error_logs_the_exception_class_but_not_its_message() { // REQ-001 OPS-7
        ILoggingEvent event = only(a -> a.storeError(new IllegalStateException("auth:user:alice")));

        assertThat(parse(event).get("error").asText()).isEqualTo("IllegalStateException");
        assertThat(LogCapture.text(List.of(event))).doesNotContain("auth:user:alice");
    }

    @Test
    void each_event_increments_its_counter() { // REQ-001 OPS-8
        audit.registerSucceeded("alice");
        audit.registerConflict("alice");
        audit.registerRejected("alice");
        audit.loginSucceeded("alice");
        audit.loginFailed("alice");
        audit.loginFailed("alice");
        audit.meRejected();
        audit.storeError(new IllegalStateException());

        assertThat(count("auth.register", "success")).isEqualTo(1);
        assertThat(count("auth.register", "conflict")).isEqualTo(1);
        assertThat(count("auth.register", "rejected")).isEqualTo(1);
        assertThat(count("auth.login", "success")).isEqualTo(1);
        assertThat(count("auth.login", "failure")).isEqualTo(2);
        assertThat(meters.get("auth.me.rejected").counter().count()).isEqualTo(1);
        assertThat(meters.get("auth.store.errors").counter().count()).isEqualTo(1);
    }

    @Test
    void a_missing_secret_does_not_stop_the_refusal_from_being_audited() { // REQ-001 OPS-7 (AC-13)
        AuthAudit unkeyed = audit("");

        try (LogCapture capture = new LogCapture()) {
            unkeyed.startupRefused();
            unkeyed.loginFailed("alice");

            assertThat(capture.appEvents()).hasSize(2);
            assertThat(LogCapture.text(capture.appEvents())).doesNotContain("alice", "usernameHash");
        }
    }

    private void assertFailure(Consumer<AuthAudit> action, String name, String outcome) {
        ILoggingEvent event = only(action);
        assertThat(parse(event).get("event").asText()).isEqualTo(name);
        assertThat(parse(event).get("outcome").asText()).isEqualTo(outcome);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
    }

    private double count(String name, String outcome) {
        return meters.get(name).tag("outcome", outcome).counter().count();
    }

    private String hashFor(AuthAudit target, String username) {
        try (LogCapture capture = new LogCapture()) {
            target.loginSucceeded(username);
            return parse(capture.appEvents().get(0)).get("usernameHash").asText();
        }
    }

    private ILoggingEvent only(Consumer<AuthAudit> action) {
        try (LogCapture capture = new LogCapture()) {
            action.accept(audit);
            assertThat(capture.appEvents()).hasSize(1);
            return capture.appEvents().get(0);
        }
    }

    private static JsonNode parse(ILoggingEvent event) {
        try {
            return new ObjectMapper().readTree(event.getFormattedMessage());
        } catch (Exception e) {
            throw new AssertionError("audit line is not JSON", e);
        }
    }

    private static byte[] hmac(byte[] key, String input) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
    }
}
