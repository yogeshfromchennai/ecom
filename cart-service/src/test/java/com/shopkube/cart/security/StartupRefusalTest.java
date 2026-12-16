package com.shopkube.cart.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.cart.audit.AuditLog;
import com.shopkube.cart.support.LogCapture;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** REQ-002 AC-16 (weak key refuses startup), OPS-1 (JWT_SECRET setting), OPS-9 (startup_refused). */
class StartupRefusalTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AuditLog.class, JwtConfig.class);

    @ParameterizedTest(name = "[{index}] refused")
    @ValueSource(strings = {"", "   ", "changeme", "short-but-not-obvious-key-1234", "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"})
    void weakKeyRefusesStartupWithoutEchoingIt(String key) {
        try (LogCapture logs = new LogCapture()) {
            runner.withPropertyValues("jwt.secret=" + key).run(context -> {
                assertThat(context).hasFailed();
                List<String> messages = new ArrayList<>();
                for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                    messages.add(String.valueOf(t.getMessage()));
                }
                String all = String.join("\n", messages);
                assertThat(all).contains("JWT_SECRET");
                if (!key.isBlank()) {
                    assertThat(all).doesNotContain(key);
                }
                assertThat(logs.audit("startup_refused")).singleElement().asString()
                        .contains("\"setting\":\"JWT_SECRET\"");
                if (!key.isBlank()) {
                    assertThat(LogCapture.text(logs.events())).doesNotContain(key);
                }
            });
        }
    }

    @Test
    void missingKeyRefusesStartup() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void strongKeyStarts() {
        runner.withPropertyValues("jwt.secret=unit-test-signing-key-0123456789abcdefghijklmnop")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
