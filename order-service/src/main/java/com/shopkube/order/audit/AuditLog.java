package com.shopkube.order.audit;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shopkube.order.Outcome;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.stereotype.Component;

/**
 * One JSON log line per event (OPS-7, OPS-9, REL-3). The methods take no token, header, key or username, so
 * none of them can reach the log through here (SEC-7).
 */
@Component
public class AuditLog {

    /** MDC key for the request id, set by {@link RequestIdFilter}. */
    public static final String REQUEST_ID_KEY = "requestId";

    static final String SERVICE = "order-service";

    private static final Logger LOG = LoggerFactory.getLogger(AuditLog.class);

    private final Clock clock;

    public AuditLog(Clock clock) {
        this.clock = clock;
    }

    /** A request was refused with 401; {@code reason} is a fixed word such as {@code bad_token}. */
    public void authRejected(String reason) {
        ObjectNode line = event("auth_rejected", reason);
        putRequestId(line);
        write(Level.WARN, line);
    }

    /** Only the setting name is written, never its value. */
    public void startupRefused(String setting) {
        ObjectNode line = event("startup_refused", "refused");
        line.put("setting", setting);
        write(Level.WARN, line);
    }

    /** An unexpected error became a 500; only the exception class name is written, never its message (SEC-7). */
    public void unhandledError(String type) {
        ObjectNode line = event("unhandled_error", "error");
        line.put("type", type);
        putRequestId(line);
        write(Level.ERROR, line);
    }

    /**
     * The order was recorded but clearing the cart failed (AC-19, OPS-8). Only the order id and the downstream
     * status (null for a timeout or refused connection) are written, never a token, body or exception message.
     */
    public void cartClearFailed(long orderId, Integer downstreamStatus) {
        ObjectNode line = event("cart_clear_failed", "error");
        line.put("orderId", orderId);
        if (downstreamStatus != null) {
            line.put("downstreamStatus", downstreamStatus);
        }
        putRequestId(line);
        write(Level.WARN, line);
    }

    /**
     * The result of one checkout attempt (OPS-8). Only the outcome word, the order id (null unless confirmed), the
     * downstream status (null when there was none) and the duration are written; no username, token or message.
     */
    public void checkout(Outcome outcome, Long orderId, Integer downstreamStatus, long durationMs) {
        ObjectNode line = event("checkout", outcome.logValue());
        if (orderId != null) {
            line.put("orderId", orderId);
        }
        if (downstreamStatus != null) {
            line.put("downstreamStatus", downstreamStatus);
        }
        line.put("durationMs", durationMs);
        putRequestId(line);
        write(outcome == Outcome.CONFIRMED ? Level.INFO : Level.WARN, line);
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
