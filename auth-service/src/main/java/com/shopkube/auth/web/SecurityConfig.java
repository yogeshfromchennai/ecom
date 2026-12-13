package com.shopkube.auth.web;

import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.shopkube.auth.audit.AuthAudit;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Stateless chain: register and login are public, {@code /auth/me} needs a token, the health and metrics
 * actuator paths are open (nginx does not route them) and everything else is denied. Also holds the strict
 * JSON setting of the web boundary.
 */
@Configuration
public class SecurityConfig {

    private static final RequestMatcher ME = new AntPathRequestMatcher("/auth/me");

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AuthAudit audit) throws Exception {
        DefaultBearerTokenResolver header = new DefaultBearerTokenResolver();
        // Elsewhere a stale or broken Authorization header is ignored instead of failing the request.
        BearerTokenResolver meOnly = request -> ME.matches(request) ? header.resolve(request) : null;
        http
                // No cookies or sessions, so there is nothing for CSRF to abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        // An error dispatch must keep its status rather than be denied.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(ME).authenticated()
                        .requestMatchers("/auth/register", "/auth/login",
                                "/actuator/health/**", "/actuator/metrics/**").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(meOnly)
                        .authenticationEntryPoint((request, response, e) -> refuse(request, response, audit))
                        .jwt(jwt -> { }))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, x) -> refuse(request, response, audit))
                        .accessDeniedHandler((request, response, x) -> refuse(request, response, audit)));
        return http.build();
    }

    /** A number or boolean sent for a string field is a bad request, not a value to convert (api.md). */
    @Bean
    Jackson2ObjectMapperBuilderCustomizer strictStrings() {
        return builder -> builder.postConfigurer(mapper -> mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }

    /**
     * {@code /auth/me} answers 401 without naming the cause (AC-11). Every other denied path does not exist
     * for a client, so it answers 404.
     */
    private static void refuse(HttpServletRequest request, HttpServletResponse response, AuthAudit audit)
            throws IOException {
        if (!ME.matches(request)) {
            ApiExceptionHandler.write(response, HttpStatus.NOT_FOUND, ApiExceptionHandler.NOT_FOUND);
            return;
        }
        audit.meRejected();
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ApiExceptionHandler.write(response, HttpStatus.UNAUTHORIZED, ApiExceptionHandler.UNAUTHORIZED);
    }
}
