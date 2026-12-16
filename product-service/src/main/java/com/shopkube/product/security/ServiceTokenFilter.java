package com.shopkube.product.security;

import static org.springframework.security.web.util.matcher.AntPathRequestMatcher.antMatcher;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Grants {@link SecurityConfig#SERVICE_RESERVE} to a caller that sends the right {@code X-Service-Token} (ADR-0003,
 * SEC-3). It acts only on {@code POST /products/{id}/reserve} without any {@code Authorization} header, so a bearer
 * header always wins and the service token is then ignored. A wrong token is not authenticated: the request goes on
 * unauthenticated, is answered 401, and {@link SecurityErrors} logs {@code bad_service_token}.
 */
public class ServiceTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Service-Token";
    /** Request attribute telling {@link SecurityErrors} that a token was sent and did not match. */
    static final String BAD_TOKEN_ATTRIBUTE = ServiceTokenFilter.class.getName() + ".bad";

    private static final RequestMatcher RESERVE = antMatcher(HttpMethod.POST, "/products/*/reserve");

    private final byte[] expectedDigest;

    public ServiceTokenFilter(String expected) {
        this.expectedDigest = sha256(expected);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (RESERVE.matches(request) && request.getHeader(HttpHeaders.AUTHORIZATION) == null) {
            List<String> sent = Collections.list(request.getHeaders(HEADER));
            if (!sent.isEmpty()) {
                if (sent.size() == 1 && matches(sent.get(0))) {
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            "order-service", null, List.of(new SimpleGrantedAuthority(SecurityConfig.SERVICE_RESERVE))));
                    SecurityContextHolder.setContext(context);
                } else {
                    request.setAttribute(BAD_TOKEN_ATTRIBUTE, Boolean.TRUE);
                }
            }
        }
        chain.doFilter(request, response);
    }

    /** Constant time: digests of equal length are compared with {@link MessageDigest#isEqual}. */
    private boolean matches(String sent) {
        return MessageDigest.isEqual(expectedDigest, sha256(sent));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
