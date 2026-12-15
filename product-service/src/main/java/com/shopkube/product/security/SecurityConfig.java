package com.shopkube.product.security;

import static org.springframework.security.web.util.matcher.AntPathRequestMatcher.antMatcher;

import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Deny by default (BR-3): the catalogue reads and the health probes are public, reserve needs the
 * {@code SERVICE_RESERVE} authority that only the service credential grants (BR-4), everything else needs a
 * valid token. Stateless, header token only.
 */
@Configuration
public class SecurityConfig {

    /** The authority only the service credential check grants (SEC-3); no JWT claim maps to it. */
    public static final String SERVICE_RESERVE = "SERVICE_RESERVE";

    private static final RequestMatcher PUBLIC = new OrRequestMatcher(
            antMatcher(HttpMethod.GET, "/products"),
            antMatcher(HttpMethod.GET, "/products/*"),
            antMatcher(HttpMethod.GET, "/actuator/health/**"));

    /** Static, so the audit log and the decoder can use it while this class is being built. */
    @Bean
    static Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityErrors errors, ServiceTokenConfig service)
            throws Exception {
        DefaultBearerTokenResolver header = new DefaultBearerTokenResolver();
        // On public routes a stale or broken Authorization header is ignored instead of failing the request.
        BearerTokenResolver protectedOnly = request -> PUBLIC.matches(request) ? null : header.resolve(request);
        http
                // No cookies or sessions, so there is nothing for CSRF to abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        // An error dispatch must keep its status rather than be denied.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC).permitAll()
                        // POST only: other methods on this path fall through to 401 or the 405 of api.md.
                        .requestMatchers(antMatcher(HttpMethod.POST, "/products/*/reserve"))
                                .hasAuthority(SERVICE_RESERVE)
                        .anyRequest().authenticated())
                .addFilterBefore(service.filter(), BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(protectedOnly)
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors)
                        .jwt(jwt -> { }))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors));
        return http.build();
    }
}
