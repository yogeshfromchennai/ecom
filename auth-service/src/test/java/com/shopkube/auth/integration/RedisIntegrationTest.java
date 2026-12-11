package com.shopkube.auth.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.auth.AuthServiceApplication;
import com.shopkube.auth.user.Credentials;
import com.shopkube.auth.user.Role;
import com.shopkube.auth.user.SeedOutcome;
import com.shopkube.auth.user.User;
import com.shopkube.auth.user.UserService;
import com.shopkube.auth.user.UserStore;
import com.shopkube.auth.user.UsernameTakenException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Real Redis (password protected, as in k8s) through Testcontainers. Each test starts its own application
 * contexts and uses unique usernames, so tests are independent. Skipped only when Docker is unavailable
 * (test-plan.md: confirm the CI runner has Docker; otherwise run as UAT).
 */
@Tag("redis")
@Testcontainers(disabledWithoutDocker = true)
class RedisIntegrationTest {

    private static final String REDIS_PASSWORD = "it-redis-pass-0123456789";
    private static final String KEY = "integration-test-key-0123456789abcdefghijklmnop";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
            .withExposedPorts(6379);

    private static ConfigurableApplicationContext start(String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--JWT_SECRET=" + KEY,
                "--BCRYPT_COST=10",
                "--spring.data.redis.host=" + REDIS.getHost(),
                "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                "--spring.data.redis.password=" + REDIS_PASSWORD,
                "--ADMIN_USERNAME=",
                "--ADMIN_PASSWORD="));
        args.addAll(List.of(extra));
        return new SpringApplicationBuilder(AuthServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(args.toArray(new String[0]));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void ac15_users_registered_before_a_restart_can_still_log_in() { // REQ-001 AC-15
        String name = unique("alice");
        try (ConfigurableApplicationContext first = start()) {
            first.getBean(UserService.class).register(new Credentials(name, "Passw0rdX"));
        }
        try (ConfigurableApplicationContext second = start()) {
            User u = second.getBean(UserService.class).login(new Credentials(name, "Passw0rdX"));
            assertThat(u.username()).isEqualTo(name);
            assertThat(u.roles()).containsExactly(Role.CUSTOMER);
        }
    }

    @Test
    void ac15_store_uses_the_prefixed_key_and_never_saves_the_plain_password() { // REQ-001 AC-15 (BR-5)
        String name = unique("carol");
        try (ConfigurableApplicationContext ctx = start()) {
            ctx.getBean(UserService.class).register(new Credentials(name, "Passw0rdX"));
            String raw = ctx.getBean(StringRedisTemplate.class).opsForValue().get("auth:user:" + name);
            assertThat(raw).isNotNull().doesNotContain("Passw0rdX").contains("$2");
        }
    }

    @Test
    void ac15_store_create_if_absent_is_atomic_and_find_returns_empty_for_unknown() { // REQ-001 AC-15
        String name = unique("dave");
        try (ConfigurableApplicationContext ctx = start()) {
            UserService users = ctx.getBean(UserService.class);
            users.register(new Credentials(name, "Passw0rdX"));
            UserStore store = ctx.getBean(UserStore.class);

            assertThat(store.find(name)).isPresent();
            assertThat(store.find(unique("nobody"))).isEmpty();
            assertThat(store.createIfAbsent(store.find(name).orElseThrow())).isFalse();
        }
    }

    @Test
    void ac12_restart_does_not_duplicate_or_overwrite_the_seeded_admin() { // REQ-001 AC-12
        String admin = unique("admin");
        String firstHash;
        try (ConfigurableApplicationContext first = start("--ADMIN_USERNAME=" + admin,
                "--ADMIN_PASSWORD=Adm1nPassw0rd")) {
            firstHash = first.getBean(UserStore.class).find(admin).orElseThrow().passwordHash();
            assertThat(firstHash).startsWith("$2");
        }
        try (ConfigurableApplicationContext second = start("--ADMIN_USERNAME=" + admin,
                "--ADMIN_PASSWORD=Chang3dPassw0rd")) {
            UserService users = second.getBean(UserService.class);

            assertThat(second.getBean(UserStore.class).find(admin).orElseThrow().passwordHash()).isEqualTo(firstHash);
            assertThat(users.login(new Credentials(admin, "Adm1nPassw0rd")).roles()).containsExactly(Role.ADMIN);
            assertThat(users.seedAdmin(admin, "Chang3dPassw0rd")).isEqualTo(SeedOutcome.SKIPPED);
        }
    }

    @Test
    void ac18_twenty_parallel_registers_of_one_name_yield_one_success_and_nineteen_conflicts() throws Exception { // REQ-001 AC-18
        String name = unique("bob");
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try (ConfigurableApplicationContext ctx = start()) {
            UserService users = ctx.getBean(UserService.class);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<Boolean> task = () -> {
                    go.await();
                    try {
                        users.register(new Credentials(name, "Passw0rdX"));
                        return true;
                    } catch (UsernameTakenException e) {
                        return false;
                    }
                };
                results.add(pool.submit(task));
            }
            go.countDown();
            int created = 0;
            for (Future<Boolean> f : results) {
                if (f.get()) {
                    created++;
                }
            }
            assertThat(created).isEqualTo(1);
            assertThat(n - created).isEqualTo(19);
        } finally {
            pool.shutdownNow();
        }
    }
}
