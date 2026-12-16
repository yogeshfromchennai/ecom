package com.shopkube.product.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.product.audit.AuditLog;
import com.shopkube.product.support.LogCapture;
import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.TestKeys;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** REQ-002 AC-16, OPS-1, OPS-9: a missing or weak JWT_SECRET refuses startup, and the value is never shown. */
class JwtConfigStartupTest {

    @Configuration
    @Import({JwtConfig.class, AuditLog.class})
    static class Wiring {
        @Bean
        Clock clock() {
            return new MutableClock();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class);

    // REQ-002 AC-16: unset, short or placeholder keys refuse startup with one startup_refused line
    @ParameterizedTest
    @ValueSource(strings = {"", "short-but-not-obvious-key-1234", "changeme", "ChangeMe",
            "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"})
    void weakKeyRefusesStartup(String secret) throws Exception {
        try (LogCapture logs = new LogCapture()) {
            runner.withPropertyValues("jwt.secret=" + secret).run(context -> {
                assertThat(context).hasFailed();
                Throwable root = rootCause(context.getStartupFailure());
                assertThat(root).isInstanceOf(IllegalStateException.class);
                assertThat(root.getMessage()).contains("JWT_SECRET");
                if (!secret.isEmpty()) {
                    assertThat(root.getMessage()).doesNotContain(secret);
                }
            });

            logs.attach();
            List<JsonNode> lines = startupRefusedLines(logs);
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).get("setting").asText()).isEqualTo("JWT_SECRET");
            if (!secret.isEmpty()) {
                assertThat(LogCapture.text(logs.events())).doesNotContain(secret);
            }
        }
    }

    // REQ-002 AC-16: no setting at all is also refused
    @Test
    void missingKeyRefusesStartup() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    // REQ-002 AC-16: a strong key starts the context with a decoder
    @Test
    void strongKeyStarts() {
        runner.withPropertyValues("jwt.secret=" + TestKeys.SECRET)
                .run(context -> assertThat(context).hasNotFailed().hasBean("jwtDecoder"));
    }

    private static List<JsonNode> startupRefusedLines(LogCapture logs) throws Exception {
        ObjectMapper json = new ObjectMapper();
        java.util.ArrayList<JsonNode> found = new java.util.ArrayList<>();
        for (var e : logs.appEvents()) {
            if (e.getFormattedMessage().startsWith("{")) {
                JsonNode line = json.readTree(e.getFormattedMessage());
                if ("startup_refused".equals(line.path("event").asText())) {
                    found.add(line);
                }
            }
        }
        return found;
    }

    private static Throwable rootCause(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}
