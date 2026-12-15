package com.shopkube.product.audit;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One JSON log line per security event (OPS-7, OPS-9, REL-3). The methods take no token, header or raw
 * username: a username is written only as a keyed hash (SEC-7).
 */
@Component
public class AuditLog {

    /** MDC key for the request id, set by {@code RequestIdFilter}. */
    public static final String REQUEST_ID_KEY = "requestId";

    static final String SERVICE = "product-service";

    private static final Logger LOG = LoggerFactory.getLogger(AuditLog.class);

    private final Clock clock;
    private final UsernameHasher hasher;

    public AuditLog(@Value("${jwt.secret:}") String secret, Clock clock) {
        this.clock = clock;
        // A missing key must not fail here: the key check refuses startup with its own message (AC-16).
        this.hasher = secret == null || secret.isEmpty() ? null : new UsernameHasher(secret);
    }

    /** A request was refused with 401; {@code reason} is a fixed word such as {@code bad_token}. */
    public void authRejected(String reason) {
        ObjectNode line = event("auth_rejected", reason);
        putRequestId(line);
        write(Level.WARN, line);
    }

    /** A verified user token was used on reserve (403). */
    public void reserveDenied(String username) {
        ObjectNode line = event("reserve_denied", "denied");
        if (username != null && hasher != null) {
            line.put("usernameHash", hasher.hash(username));
        }
        putRequestId(line);
        write(Level.WARN, line);
    }

    /** Only the setting name is written, never its value. */
    public void startupRefused(String setting) {
        ObjectNode line = event("startup_refused", "refused");
        line.put("setting", setting);
        write(Level.WARN, line);
    }

    /** The route log: method, matched route pattern (never the raw path) and status. */
    public void route(String method, String route, int status) {
        ObjectNode line = event("route", status >= 400 ? "error" : "ok");
        line.put("method", method);
        line.put("route", route);
        line.put("status", status);
        putRequestId(line);
        write(Level.INFO, line);
    }

    private ObjectNode event(String name, String outcome) {
        ObjectNode line = JsonNodeFactory.instance.objectNode();
        line.put("time", clock.instant().toString());
        line.put("service", SERVICE);
        line.put("event", name);
        line.put("outcome", outcome);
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
