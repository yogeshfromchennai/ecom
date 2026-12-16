package com.shopkube.product.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.product.audit.AuditLog;
import com.shopkube.product.support.LogCapture;
import com.shopkube.product.support.MutableClock;
import com.shopkube.product.support.TestKeys;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** REQ-002 AC-16, SEC-4, OPS-2: a missing or weak RESERVE_SERVICE_TOKEN refuses startup, and is never shown. */
class ServiceTokenConfigStartupTest {

    @Configuration
    @Import({ServiceTokenConfig.class, AuditLog.class})
    static class Wiring {
        @Bean
        Clock clock() {
            return new MutableClock();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Wiring.class).withPropertyValues("jwt.secret=" + TestKeys.SECRET);

    // REQ-002 AC-16, SEC-4: unset, short, placeholder, spaced or key-equal credentials refuse startup
    @ParameterizedTest
    @ValueSource(strings = {"", "short-service-token", "changeme", "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz",
            "has a space in it 0123456789abcdefghijklmnop", TestKeys.SECRET})
    void weakTokenRefusesStartup(String token) throws Exception {
        try (LogCapture logs = new LogCapture()) {
            runner.withPropertyValues("reserve.service-token=" + token).run(context -> {
                assertThat(context).hasFailed();
                Throwable root = context.getStartupFailure();
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                assertThat(root).isInstanceOf(IllegalStateException.class);
                assertThat(root.getMessage()).contains("RESERVE_SERVICE_TOKEN");
                if (!token.isEmpty()) {
                    assertThat(root.getMessage()).doesNotContain(token);
                }
            });

            logs.attach();
            ObjectMapper json = new ObjectMapper();
            List<JsonNode> lines = new ArrayList<>();
            for (var e : logs.appEvents()) {
                if (e.getFormattedMessage().startsWith("{")) {
                    JsonNode line = json.readTree(e.getFormattedMessage());
                    if ("startup_refused".equals(line.path("event").asText())) {
                        lines.add(line);
                    }
                }
            }
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).get("setting").asText()).isEqualTo("RESERVE_SERVICE_TOKEN");
            if (!token.isEmpty()) {
                assertThat(LogCapture.text(logs.events())).doesNotContain(token);
            }
        }
    }

    // REQ-002 AC-16: no setting at all is refused
    @Test
    void missingTokenRefusesStartup() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    // REQ-002 AC-16: a strong token starts the context
    @Test
    void strongTokenStarts() {
        runner.withPropertyValues("reserve.service-token=" + TestKeys.SERVICE_TOKEN)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ServiceTokenConfig.class));
    }
}
