package com.shopkube.cart.audit;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.stereotype.Component;

/**
 * One JSON log line per event (OPS-7, OPS-9, REL-3). The methods take no token, header, key, username or
 * exception, so none of them can reach the log through here (SEC-7).
 */
@Component
public class AuditLog {

    /** MDC key for the request id, set by {@link RequestIdFilter}. */
    public static final String REQUEST_ID_KEY = "requestId";

    static final String SERVICE = "cart-service";

    private static final Logger LOG = LoggerFactory.getLogger(AuditLog.class);

    private final Clock clock = Clock.systemUTC();

    /** @param reason {@code no_credentials} or {@code bad_token}; never shown to the caller */
    public void authRejected(String reason) {
        ObjectNode line = event("auth_rejected");
        line.put("outcome", reason);
        write(Level.WARN, line);
    }

    /** @param setting the name of the setting, never its value */
    public void startupRefused(String setting) {
        ObjectNode line = event("startup_refused");
        line.put("setting", setting);
        write(Level.WARN, line);
    }

    /** One line per request for the success metric: the route pattern, never the path (it can hold a user). */
    public void route(String method, String route, int status) {
        ObjectNode line = event("request");
        line.put("method", method);
        line.put("route", route);
        line.put("status", status);
        write(Level.INFO, line);
    }

    private ObjectNode event(String name) {
        ObjectNode line = JsonNodeFactory.instance.objectNode();
        line.put("timestamp", clock.instant().toString());
        line.put("service", SERVICE);
        line.put("event", name);
        String requestId = MDC.get(REQUEST_ID_KEY);
        if (requestId != null) {
            line.put(REQUEST_ID_KEY, requestId);
        }
        return line;
    }

    private static void write(Level level, ObjectNode line) {
        LOG.atLevel(level).log(line.toString());
    }
}
