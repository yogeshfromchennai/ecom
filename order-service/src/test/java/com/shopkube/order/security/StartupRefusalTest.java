package com.shopkube.order.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.order.audit.AuditLog;
import com.shopkube.order.support.LogCapture;
import com.shopkube.order.support.MutableClock;
import com.shopkube.order.support.TestKeys;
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

/** REQ-002 AC-16, OPS-1, OPS-2, OPS-9, SEC-4: a missing or weak key or credential refuses startup, unshown. */
class StartupRefusalTest {

    @Configuration
    @Import({JwtConfig.class, ServiceCredentialConfig.class, AuditLog.class})
    static class Wiring {
        @Bean
        Clock clock() {
            return new MutableClock();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class);

    // REQ-002 AC-16, OPS-1: unset, short or placeholder keys refuse startup with one startup_refused line
    @ParameterizedTest
    @ValueSource(strings = {"", "short-but-not-obvious-key-1234", "changeme", "ChangeMe",
            "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"})
    void weakKeyRefusesStartup(String secret) throws Exception {
        refused("jwt.secret=" + secret, "reserve.service-token=" + TestKeys.SERVICE_TOKEN, "JWT_SECRET", secret);
    }

    // REQ-002 SEC-4, OPS-2: weak, spaced, non-ASCII or key-equal credentials refuse startup
    @ParameterizedTest
    @ValueSource(strings = {"", "too-short-credential-12345", "changeme", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            "service credential ZYXWVUTSRQPONMLKJIHGFEDCBA-01", "service-credential-éè-ZYXWVUTSRQPONMLKJIHGFEDCBA",
            TestKeys.SECRET})
    void weakServiceTokenRefusesStartup(String token) throws Exception {
        refused("jwt.secret=" + TestKeys.SECRET, "reserve.service-token=" + token, "RESERVE_SERVICE_TOKEN", token);
    }

    // REQ-002 AC-16: no settings at all is also refused
    @Test
    void missingSettingsRefuseStartup() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    // REQ-002 AC-16, SEC-4: strong values start the context with a decoder
    @Test
    void strongValuesStart() {
        runner.withPropertyValues("jwt.secret=" + TestKeys.SECRET, "reserve.service-token=" + TestKeys.SERVICE_TOKEN)
                .run(context -> assertThat(context).hasNotFailed().hasBean("jwtDecoder")
                        .getBean(ServiceCredentialConfig.class).extracting(ServiceCredentialConfig::token)
                        .isEqualTo(TestKeys.SERVICE_TOKEN));
    }

    private void refused(String secretProp, String tokenProp, String setting, String value) throws Exception {
        try (LogCapture logs = new LogCapture()) {
            runner.withPropertyValues(secretProp, tokenProp).run(context -> {
                assertThat(context).hasFailed();
                Throwable root = rootCause(context.getStartupFailure());
                assertThat(root).isInstanceOf(IllegalStateException.class);
                assertThat(root.getMessage()).contains(setting);
                if (!value.isEmpty()) {
                    assertThat(root.getMessage()).doesNotContain(value);
                }
            });

            logs.attach();
            List<JsonNode> lines = startupRefusedLines(logs);
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).get("setting").asText()).isEqualTo(setting);
            if (!value.isEmpty()) {
                assertThat(LogCapture.text(logs.events())).doesNotContain(value);
            }
        }
    }

    private static List<JsonNode> startupRefusedLines(LogCapture logs) throws Exception {
        ObjectMapper json = new ObjectMapper();
        List<JsonNode> found = new ArrayList<>();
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
