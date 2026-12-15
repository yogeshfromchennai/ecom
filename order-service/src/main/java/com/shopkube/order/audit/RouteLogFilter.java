package com.shopkube.order.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Logs method, route pattern and status of every request (REL-3). The pattern is the mapped one, such as
 * {@code /orders/{user}}, or {@code unmatched}: the raw path is never logged because it can carry a user name
 * (SEC-7). Runs right after {@link RequestIdFilter}, so refused requests are counted too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RouteLogFilter extends OncePerRequestFilter {

    static final String UNMATCHED = "unmatched";

    private final AuditLog audit;

    public RouteLogFilter(AuditLog audit) {
        this.audit = audit;
    }

    /** Probes are skipped: they would flood the log. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            audit.route(safeMethod(request.getMethod()), pattern instanceof String p ? p : UNMATCHED,
                    response.getStatus());
        }
    }

    /** The method comes from the client, so only the standard ones are written. */
    private static String safeMethod(String method) {
        return switch (method) {
            case "GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE" -> method;
            default -> "OTHER";
        };
    }
}
