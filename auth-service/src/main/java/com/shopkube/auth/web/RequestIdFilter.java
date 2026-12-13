package com.shopkube.auth.web;

import com.shopkube.auth.audit.AuthAudit;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts a request id in the MDC to correlate log lines (OPS-7). Runs first, so filters that reject a
 * request are covered. A client-supplied {@code X-Request-Id} is used only when it cannot inject into the
 * log (SEC-8); otherwise a new id is generated.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Request-Id";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HEADER);
        boolean usable = header != null && SAFE_ID.matcher(header).matches();
        MDC.put(AuthAudit.REQUEST_ID_KEY, usable ? header : UUID.randomUUID().toString());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(AuthAudit.REQUEST_ID_KEY);
        }
    }
}
