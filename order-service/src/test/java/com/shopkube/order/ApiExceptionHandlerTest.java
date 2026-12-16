package com.shopkube.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.order.audit.AuditLog;
import com.shopkube.order.support.LogCapture;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** REQ-002 api.md, SEC-7: framework and unexpected errors use the single error shape, with no detail. */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // An unexpected (non-CheckoutException) failure whose message names a host: it must never reach the caller.
        CartClient cart = mock(CartClient.class);
        when(cart.read(anyString())).thenThrow(new IllegalStateException("cannot reach localhost:1"));
        AuditLog audit = new AuditLog(Clock.systemUTC());
        CheckoutService checkout = new CheckoutService(cart, mock(ReservationClient.class), audit);
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(checkout))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new ApiExceptionHandler(audit)).build();
        // no security chain in a standalone setup: put the verified token where the chain would
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject("alice").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void expectError(ResultActions r, int status, String message) throws Exception {
        r.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\"}", true));
    }

    // REQ-002 api.md: wrong method is 405
    @Test
    void methodNotAllowed() throws Exception {
        expectError(mvc.perform(post("/orders/me")), 405, "Method not allowed");
    }

    // REQ-002 api.md: an unmapped path is 404
    @Test
    void notFound() throws Exception {
        expectError(mvc.perform(get("/nothing/here")), 404, "Not found");
    }

    // REQ-002 SEC-7: an unexpected error is a 500 whose body names neither host nor exception
    @Test
    void unexpectedErrorIsGeneric() throws Exception {
        ResultActions r = mvc.perform(post("/orders/me/checkout").header("Authorization", "Bearer t"));

        expectError(r, 500, "Internal server error");
        r.andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("localhost"))));
    }

    // REQ-002 OPS-10, R8, SEC-7: the 500 is one JSON audit event with the requestId and the exception type only
    @Test
    void unexpectedErrorIsLoggedAsJsonWithRequestId() throws Exception {
        MDC.put(AuditLog.REQUEST_ID_KEY, "req-500-abc");
        try (LogCapture logs = new LogCapture()) {
            mvc.perform(post("/orders/me/checkout").header("Authorization", "Bearer t"));

            List<JsonNode> lines = new ArrayList<>();
            for (ILoggingEvent e : logs.appEvents()) {
                if (e.getFormattedMessage().startsWith("{")) {
                    JsonNode line = new ObjectMapper().readTree(e.getFormattedMessage());
                    if ("unhandled_error".equals(line.path("event").asText())) {
                        lines.add(line);
                    }
                }
            }
            assertThat(lines).hasSize(1);
            JsonNode line = lines.get(0);
            assertThat(line.get("requestId").asText()).isEqualTo("req-500-abc");
            assertThat(line.get("service").asText()).isEqualTo("order-service");
            assertThat(line.get("outcome").asText()).isEqualTo("error");
            assertThat(line.hasNonNull("type")).isTrue();
            assertThat(line.hasNonNull("time")).isTrue();
            assertThat(LogCapture.text(logs.appEvents())).doesNotContain("localhost");
        } finally {
            MDC.remove(AuditLog.REQUEST_ID_KEY);
        }
    }
}
