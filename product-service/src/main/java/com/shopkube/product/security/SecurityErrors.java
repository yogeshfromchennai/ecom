package com.shopkube.product.security;

import com.shopkube.product.ApiExceptionHandler;
import com.shopkube.product.audit.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * The JSON 401 and 403 of api.md. Neither names a cause: the reason goes to the audit log only (OPS-7, SEC-7).
 */
@Component
public class SecurityErrors implements AuthenticationEntryPoint, AccessDeniedHandler {

    static final String NO_CREDENTIALS = "no_credentials";
    static final String BAD_TOKEN = "bad_token";
    static final String BAD_SERVICE_TOKEN = "bad_service_token";

    private final AuditLog audit;

    public SecurityErrors(AuditLog audit) {
        this.audit = audit;
    }

    /** No credential, or a bearer token that failed verification. */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        String reason = NO_CREDENTIALS;
        if (e instanceof OAuth2AuthenticationException) {
            reason = BAD_TOKEN;
        } else if (request.getAttribute(ServiceTokenFilter.BAD_TOKEN_ATTRIBUTE) != null) {
            reason = BAD_SERVICE_TOKEN;
        }
        audit.authRejected(reason);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ApiExceptionHandler.write(response, HttpStatus.UNAUTHORIZED, ApiExceptionHandler.UNAUTHORIZED);
    }

    /** A verified user without the authority the route needs: a shopper token on reserve (AC-12). */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        audit.reserveDenied(who instanceof JwtAuthenticationToken jwt ? jwt.getName() : null);
        ApiExceptionHandler.write(response, HttpStatus.FORBIDDEN, ApiExceptionHandler.FORBIDDEN);
    }
}
