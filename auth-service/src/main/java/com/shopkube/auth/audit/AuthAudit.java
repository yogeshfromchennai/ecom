package com.shopkube.auth.audit;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shopkube.auth.AuthProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.stereotype.Component;

/**
 * The audit trail (OPS-7) and business counters (OPS-8): one JSON log line per event. The methods take
 * only a username, which is never written in clear (SEC-8), so passwords, hashes and tokens cannot reach
 * the log through here. Failures are logged at WARN.
 */
@Component
public class AuthAudit {

    /** MDC key for the request id, set by {@code RequestIdFilter}. */
    public static final String REQUEST_ID_KEY = "requestId";

    /** Result of the admin seed (AC-12, AC-14, SEC-3). */
    public enum AdminSeed {
        CREATED(Level.INFO),
        SKIPPED(Level.INFO),
        CONFLICT(Level.WARN),
        NOT_CONFIGURED(Level.WARN),
        FAILED(Level.WARN);

        private final Level level;

        AdminSeed(Level level) {
            this.level = level;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(AuthAudit.class);

    private final Clock clock;
    private final UsernameHasher hasher;
    private final Counter registerSuccess;
    private final Counter registerConflict;
    private final Counter registerRejected;
    private final Counter loginSuccess;
    private final Counter loginFailure;
    private final Counter meRejected;
    private final Counter storeErrors;

    public AuthAudit(AuthProperties properties, Clock clock, MeterRegistry meters) {
        this.clock = clock;
        // A missing secret must not fail here: the key check refuses startup with its own message (AC-13).
        String secret = properties.jwt().secret();
        this.hasher = secret.isEmpty() ? null : new UsernameHasher(secret);
        this.registerSuccess = meters.counter("auth.register", "outcome", "success");
        this.registerConflict = meters.counter("auth.register", "outcome", "conflict");
        this.registerRejected = meters.counter("auth.register", "outcome", "rejected");
        this.loginSuccess = meters.counter("auth.login", "outcome", "success");
        this.loginFailure = meters.counter("auth.login", "outcome", "failure");
        this.meRejected = meters.counter("auth.me.rejected");
        this.storeErrors = meters.counter("auth.store.errors");
    }

    public void registerSucceeded(String username) {
        registerSuccess.increment();
        write(Level.INFO, userEvent("register", "success", username));
    }

    public void registerConflict(String username) {
        registerConflict.increment();
        write(Level.WARN, userEvent("register", "conflict", username));
    }

    /** Input failed validation; {@code username} may be null or malformed. */
    public void registerRejected(String username) {
        registerRejected.increment();
        write(Level.WARN, userEvent("register", "rejected", username));
    }

    public void loginSucceeded(String username) {
        loginSuccess.increment();
        write(Level.INFO, userEvent("login", "success", username));
    }

    /** Deliberately carries no reason, so unknown user and wrong password look the same (BR-4). */
    public void loginFailed(String username) {
        loginFailure.increment();
        write(Level.WARN, userEvent("login", "failure", username));
    }

    public void meRejected() {
        meRejected.increment();
        ObjectNode line = event("me_rejected");
        putRequestId(line);
        write(Level.WARN, line);
    }

    public void adminSeed(AdminSeed outcome) {
        ObjectNode line = event("admin_seed");
        line.put("outcome", outcome.name().toLowerCase(Locale.ROOT));
        write(outcome.level, line);
    }

    public void startupRefused() {
        write(Level.WARN, event("startup_refused"));
    }

    /** Records the exception class only: store messages can quote keys or values (SEC-6). */
    public void storeError(Throwable cause) {
        storeErrors.increment();
        ObjectNode line = event("store_error");
        line.put("error", cause.getClass().getSimpleName());
        putRequestId(line);
        write(Level.WARN, line);
    }

    private ObjectNode event(String name) {
        ObjectNode line = JsonNodeFactory.instance.objectNode();
        line.put("timestamp", clock.instant().toString());
        line.put("event", name);
        return line;
    }

    private ObjectNode userEvent(String name, String outcome, String username) {
        ObjectNode line = event(name);
        line.put("outcome", outcome);
        if (username != null && hasher != null) {
            line.put("usernameHash", hasher.hash(username));
        }
        putRequestId(line);
        return line;
    }

    private static void putRequestId(ObjectNode line) {
        String requestId = MDC.get(REQUEST_ID_KEY);
        if (requestId != null) {
            line.put(REQUEST_ID_KEY, requestId);
        }
    }

    private static void write(Level level, ObjectNode line) {
        LOG.atLevel(level).log(line.toString());
    }
}
