package com.shopkube.cart.audit;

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
 * Logs method, route pattern and status of each request (REL-3). It wraps the security chain, so 401 answers
 * are counted. The pattern ({@code /cart/me/items}) is logged, not the path, so no user or token is. Probes
 * are skipped: they would flood the log.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RouteLogFilter extends OncePerRequestFilter {

    static final String UNMATCHED = "unmatched";

    private final AuditLog audit;

    public RouteLogFilter(AuditLog audit) {
        this.audit = audit;
    }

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
            audit.route(request.getMethod(), pattern instanceof String p ? p : UNMATCHED, response.getStatus());
        }
    }
}
