package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopkube.auth.support.AuthTestConfig;
import com.shopkube.auth.support.LogCapture;
import com.shopkube.auth.user.Credentials;
import com.shopkube.auth.user.InMemoryUserStore;
import com.shopkube.auth.user.Role;
import com.shopkube.auth.user.User;
import com.shopkube.auth.user.UserService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Startup behaviour (AC-12 seed on start, AC-13 key check, AC-14 admin credentials). Each test boots the real
 * application with command-line style properties and the in-memory store. No Redis needed: the seed path with
 * an in-memory store never touches the network.
 */
@ExtendWith(OutputCaptureExtension.class)
class StartupConfigTest {

    private static final String GOOD_KEY = "startup-test-key-0123456789abcdefghijklmnopqrs";

    private static ConfigurableApplicationContext start(String... args) {
        return builder().run(arguments(args));
    }

    /**
     * Starts the application with {@code logs} capturing it. Startup re-initialises Logback and drops appenders,
     * so the capture is re-attached once logging is set up, before any bean is created.
     */
    private static ConfigurableApplicationContext start(LogCapture logs, String... args) {
        ApplicationListener<ApplicationContextInitializedEvent> attach = event -> logs.attach();
        return builder().listeners(attach).run(arguments(args));
    }

    private static SpringApplicationBuilder builder() {
        return new SpringApplicationBuilder(AuthServiceApplication.class, AuthTestConfig.class)
                .web(WebApplicationType.SERVLET);
    }

    private static String[] arguments(String... args) {
        List<String> all = new ArrayList<>(List.of("--server.port=0", "--management.server.port=-1", "--BCRYPT_COST=10"));
        all.addAll(List.of(args));
        return all.toArray(new String[0]);
    }

    private static String chain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c.getClass().getName()).append(": ").append(c.getMessage()).append('\n');
        }
        return sb.toString();
    }

    // ---- AC-13 ----

    @ParameterizedTest
    @ValueSource(strings = {"", "short-secret-31-bytes-abcdefghi", "changeme", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void ac13_blank_short_or_placeholder_signing_key_refuses_to_start_without_printing_it(String key,
            CapturedOutput output) { // REQ-001 AC-13
        try (LogCapture logs = new LogCapture()) {
            Throwable failure = org.junit.jupiter.api.Assertions.assertThrows(Throwable.class,
                    () -> start(logs, "--JWT_SECRET=" + key, "--ADMIN_USERNAME=", "--ADMIN_PASSWORD=").close());

            String message = chain(failure);
            assertThat(message).contains("JWT_SECRET must be set and at least 32 bytes");
            // proves the capture saw the startup failure, so the "not logged" checks below are not vacuous
            assertThat(LogCapture.text(logs.events())).contains("JWT_SECRET must be set and at least 32 bytes");
            if (!key.isEmpty()) {
                assertThat(message).doesNotContain(key);
                assertThat(LogCapture.text(logs.events())).doesNotContain(key);
                assertThat(output.getAll()).doesNotContain(key);
            }
        }
    }

    @Test
    void ac13_unset_signing_key_refuses_to_start() { // REQ-001 AC-13
        assertThatThrownBy(() -> start("--ADMIN_USERNAME=", "--ADMIN_PASSWORD=").close())
                .satisfies(t -> assertThat(chain(t)).contains("JWT_SECRET must be set and at least 32 bytes"));
    }

    @Test
    void ac13_bcrypt_cost_outside_10_to_12_refuses_to_start() { // REQ-001 AC-13
        assertThatThrownBy(() -> start("--JWT_SECRET=" + GOOD_KEY, "--BCRYPT_COST=4", "--ADMIN_USERNAME=",
                "--ADMIN_PASSWORD=").close()).isInstanceOf(Exception.class);
    }

    @Test
    void ac13_a_32_byte_key_starts() { // REQ-001 AC-13
        String key32 = "k3y-0123456789-abcdefghijklmnopq";
        assertThat(key32.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(32);
        try (ConfigurableApplicationContext ctx = start("--JWT_SECRET=" + key32, "--ADMIN_USERNAME=",
                "--ADMIN_PASSWORD=")) {
            assertThat(ctx.isRunning()).isTrue();
        }
    }

    // ---- AC-14 ----

    @Test
    void ac14_missing_admin_credentials_start_without_admin_and_log_one_warning() { // REQ-001 AC-14
        try (LogCapture logs = new LogCapture();
             ConfigurableApplicationContext ctx = start(logs, "--JWT_SECRET=" + GOOD_KEY, "--ADMIN_USERNAME=",
                     "--ADMIN_PASSWORD=")) {
            assertThat(ctx.getBean(InMemoryUserStore.class).isEmpty()).isTrue();
            assertThat(logs.appWarnings()).hasSize(1);
            assertThat(LogCapture.text(logs.appWarnings())).containsIgnoringCase("admin");
        }
    }

    @Test
    void ac14_only_one_admin_variable_set_starts_without_admin() { // REQ-001 AC-14
        try (ConfigurableApplicationContext ctx = start("--JWT_SECRET=" + GOOD_KEY, "--ADMIN_USERNAME=admin",
                "--ADMIN_PASSWORD=")) {
            assertThat(ctx.getBean(InMemoryUserStore.class).isEmpty()).isTrue();
        }
    }

    @Test
    void ac14_admin_password_breaking_the_password_rule_fails_startup(CapturedOutput output) { // REQ-001 AC-14
        String weak = "Zq7#xv";   // too short; distinctive so that any leak of the value itself is found
        try (LogCapture logs = new LogCapture()) {
            assertThatThrownBy(() -> start(logs, "--JWT_SECRET=" + GOOD_KEY, "--ADMIN_USERNAME=admin",
                    "--ADMIN_PASSWORD=" + weak).close()).isInstanceOf(Exception.class);
            assertThat(LogCapture.text(logs.events())).contains("InvalidPasswordException").doesNotContain(weak);
            assertThat(output.getAll()).doesNotContain(weak);
        }
    }

    // ---- AC-12 ----

    @Test
    void ac12_startup_seeds_exactly_one_admin_with_a_bcrypt_hash_and_login_returns_admin(
            CapturedOutput output) { // REQ-001 AC-12
        try (LogCapture logs = new LogCapture();
             ConfigurableApplicationContext ctx = start(logs, "--JWT_SECRET=" + GOOD_KEY,
                     "--ADMIN_USERNAME=Root.Admin", "--ADMIN_PASSWORD=Adm1nPassw0rd")) {
            InMemoryUserStore store = ctx.getBean(InMemoryUserStore.class);
            UserService users = ctx.getBean(UserService.class);

            assertThat(store.size()).isEqualTo(1);
            User admin = store.peek("root.admin").orElseThrow();
            assertThat(admin.roles()).containsExactly(Role.ADMIN);
            assertThat(admin.passwordHash()).startsWith("$2").isNotEqualTo("Adm1nPassw0rd");
            assertThat(users.login(new Credentials("root.admin", "Adm1nPassw0rd")).roles())
                    .containsExactly(Role.ADMIN);
            assertThat(LogCapture.text(logs.events())).contains("admin_seed")
                    .doesNotContain("Adm1nPassw0rd").doesNotContain(admin.passwordHash());
            assertThat(output.getAll()).doesNotContain("Adm1nPassw0rd").doesNotContain(admin.passwordHash());
        }
    }
}
