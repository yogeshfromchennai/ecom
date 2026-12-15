package com.shopkube.order.security;

import com.shopkube.order.audit.AuditLog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Holds the credential order-service presents to product-service on reserve (SEC-4, OPS-2). A weak or missing
 * value refuses startup after one {@code startup_refused} line; no message contains the value.
 */
@Configuration
public class ServiceCredentialConfig {

    static final String SETTING = "RESERVE_SERVICE_TOKEN";

    private final String token;

    public ServiceCredentialConfig(@Value("${reserve.service-token:}") String token,
            @Value("${jwt.secret:}") String jwtSecret, AuditLog audit) {
        String problem = SecretRules.serviceTokenProblem(token, jwtSecret);
        if (problem != null) {
            audit.startupRefused(SETTING);
            throw new IllegalStateException(problem);
        }
        this.token = token;
    }

    /** The credential to send in {@code X-Service-Token} on reserve, and nowhere else. */
    public String token() {
        return token;
    }
}
