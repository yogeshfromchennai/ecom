package com.shopkube.cart.security;

import com.shopkube.cart.ApiExceptionHandler;
import com.shopkube.cart.audit.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * The JSON 401 and 403 answers of the chain (api.md). The response never says why a token was refused; the
 * audit line does (OPS-7).
 */
@Component
public class SecurityErrors implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final AuditLog audit;

    public SecurityErrors(AuditLog audit) {
        this.audit = audit;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        // A token was sent and refused (including a broken Authorization header), or none was sent.
        audit.authRejected(e instanceof OAuth2AuthenticationException ? "bad_token" : "no_credentials");
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ApiExceptionHandler.write(response, HttpStatus.UNAUTHORIZED, ApiExceptionHandler.UNAUTHORIZED);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        ApiExceptionHandler.write(response, HttpStatus.FORBIDDEN, ApiExceptionHandler.FORBIDDEN);
    }
}
