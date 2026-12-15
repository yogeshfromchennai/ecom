package com.shopkube.product.security;

import com.shopkube.product.audit.AuditLog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Checks {@code RESERVE_SERVICE_TOKEN} at startup (AC-16, SEC-4). A weak, missing or key-equal value refuses startup
 * after one {@code startup_refused} line; no message contains the value. The filter is built here, not as a bean, so
 * the servlet container does not register it a second time.
 */
@Configuration
public class ServiceTokenConfig {

    static final String SETTING = "RESERVE_SERVICE_TOKEN";

    private final String token;

    public ServiceTokenConfig(@Value("${reserve.service-token:}") String token,
                              @Value("${jwt.secret:}") String jwtSecret, AuditLog audit) {
        String problem = SecretRules.serviceTokenProblem(token, jwtSecret);
        if (problem != null) {
            audit.startupRefused(SETTING);
            throw new IllegalStateException(problem);
        }
        this.token = token;
    }

    ServiceTokenFilter filter() {
        return new ServiceTokenFilter(token);
    }
}
