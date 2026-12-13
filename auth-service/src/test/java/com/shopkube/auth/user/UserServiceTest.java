package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.audit.AuthAudit;
import com.shopkube.auth.support.AuthSpringTestBase;
import com.shopkube.auth.support.LogCapture;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;

/** Service-level rules with the in-memory store (lld.md Test design). */
class UserServiceTest extends AuthSpringTestBase {

    @Autowired
    private UserService service;
    @SpyBean
    private PasswordHasher hasher;
    @Autowired
    private AuthAudit audit;

    @Test
    void ac1_register_creates_a_customer_and_returns_a_view_without_the_hash() { // REQ-001 AC-1
        var view = service.register(new Credentials("Alice", "Passw0rdX"));

        assertThat(view.username()).isEqualTo("alice");
        assertThat(view.roles()).containsExactly("CUSTOMER");
        User stored = store.peek("alice").orElseThrow();
        assertThat(stored.roles()).containsExactly(Role.CUSTOMER);
    }

    @Test
    void ac1_user_to_string_omits_the_hash() { // REQ-001 AC-8
        service.register(new Credentials("alice", "Passw0rdX"));
        User stored = store.peek("alice").orElseThrow();
        assertThat(stored.toString()).doesNotContain(stored.passwordHash());
    }

    @Test
    void ac3_duplicate_register_throws_username_taken_and_keeps_original() { // REQ-001 AC-3
        service.register(new Credentials("alice", "Passw0rdX"));
        String before = store.peek("alice").orElseThrow().passwordHash();

        assertThatThrownBy(() -> service.register(new Credentials("ALICE", "Other1234")))
                .isInstanceOf(UsernameTakenException.class);

        assertThat(store.peek("alice").orElseThrow().passwordHash()).isEqualTo(before);
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void ac4_weak_password_throws_and_stores_nothing() { // REQ-001 AC-4
        assertThatThrownBy(() -> service.register(new Credentials("alice", "short1")))
                .isInstanceOf(InvalidPasswordException.class);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac5_invalid_username_throws_and_stores_nothing() { // REQ-001 AC-5
        assertThatThrownBy(() -> service.register(new Credentials("a b", "Passw0rdX")))
                .isInstanceOf(InvalidUsernameException.class);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac9_two_users_with_the_same_password_get_different_bcrypt_hashes() { // REQ-001 AC-9
        service.register(new Credentials("alice", "Passw0rdX"));
        service.register(new Credentials("bobby", "Passw0rdX"));

        String a = store.peek("alice").orElseThrow().passwordHash();
        String b = store.peek("bobby").orElseThrow().passwordHash();
        assertThat(a).startsWith("$2").isNotEqualTo("Passw0rdX").hasSize(60);
        assertThat(b).startsWith("$2").isNotEqualTo("Passw0rdX").hasSize(60);
        assertThat(a).isNotEqualTo(b);
        assertThat(a).contains("$10$");   // cost 10 in tests (BCRYPT_COST)
    }

    @Test
    void ac2_login_returns_the_stored_user() { // REQ-001 AC-2
        service.register(new Credentials("alice", "Passw0rdX"));
        User u = service.login(new Credentials("ALICE", "Passw0rdX"));
        assertThat(u.username()).isEqualTo("alice");
        assertThat(u.roles()).containsExactly(Role.CUSTOMER);
    }

    @Test
    void ac6_wrong_password_throws_invalid_credentials_with_exactly_one_bcrypt_check() { // REQ-001 AC-6
        service.register(new Credentials("alice", "Passw0rdX"));
        clearInvocations(hasher);

        assertThatThrownBy(() -> service.login(new Credentials("alice", "WrongPassw0rd")))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(bcryptChecks()).isEqualTo(1);
    }

    @Test
    void ac7_unknown_user_throws_the_same_exception_with_exactly_one_bcrypt_check() { // REQ-001 AC-7
        clearInvocations(hasher);

        assertThatThrownBy(() -> service.login(new Credentials("nobody", "Passw0rdX")))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(bcryptChecks()).isEqualTo(1);
    }

    @Test
    void ac7_malformed_username_skips_the_lookup_but_still_does_one_bcrypt_check() { // REQ-001 AC-7 (SEC-5)
        clearInvocations(hasher);
        store.setFailing(true);   // a lookup would surface as StoreUnavailable; the answer must stay 401-equivalent

        assertThatThrownBy(() -> service.login(new Credentials("bad name!", "Passw0rdX")))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(bcryptChecks()).isEqualTo(1);
    }

    @Test
    void ac15_store_outage_surfaces_as_store_unavailable() { // REQ-001 AC-15
        service.register(new Credentials("alice", "Passw0rdX"));
        store.setFailing(true);

        assertThatThrownBy(() -> service.register(new Credentials("bobby", "Passw0rdX")))
                .isInstanceOf(StoreUnavailableException.class);
        assertThatThrownBy(() -> service.login(new Credentials("alice", "Passw0rdX")))
                .isInstanceOf(StoreUnavailableException.class);
    }

    @Test
    void ac18_twenty_parallel_registers_of_one_name_yield_exactly_one_success() throws Exception { // REQ-001 AC-18
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < n; i++) {
                Callable<Boolean> task = () -> {
                    go.await();
                    try {
                        service.register(new Credentials("bob", "Passw0rdX"));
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
            assertThat(store.size()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- admin seed (AC-12, AC-14, SEC-3) ----

    @Test
    void ac12_seed_creates_an_admin_then_skips_without_overwriting() { // REQ-001 AC-12
        assertThat(service.seedAdmin("Admin", "Adm1nPassw0rd")).isEqualTo(SeedOutcome.CREATED);
        User first = store.peek("admin").orElseThrow();
        assertThat(first.roles()).containsExactly(Role.ADMIN);
        assertThat(first.passwordHash()).startsWith("$2").isNotEqualTo("Adm1nPassw0rd");

        assertThat(service.seedAdmin("admin", "Different1Passw0rd")).isEqualTo(SeedOutcome.SKIPPED);

        assertThat(store.size()).isEqualTo(1);
        assertThat(store.peek("admin").orElseThrow().passwordHash()).isEqualTo(first.passwordHash());
        assertThat(service.login(new Credentials("admin", "Adm1nPassw0rd")).roles()).containsExactly(Role.ADMIN);
    }

    @Test
    void ac12_seeded_admin_logs_in_through_http_with_admin_role() throws Exception { // REQ-001 AC-12
        service.seedAdmin("admin", "Adm1nPassw0rd");
        login("admin", "Adm1nPassw0rd")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.roles[0]")
                        .value("ADMIN"));
    }

    @Test
    void ac14_seed_without_credentials_reports_not_configured() { // REQ-001 AC-14
        assertThat(service.seedAdmin(null, null)).isEqualTo(SeedOutcome.NOT_CONFIGURED);
        assertThat(service.seedAdmin("", "")).isEqualTo(SeedOutcome.NOT_CONFIGURED);
        assertThat(service.seedAdmin("admin", null)).isEqualTo(SeedOutcome.NOT_CONFIGURED);
        assertThat(service.seedAdmin(null, "Adm1nPassw0rd")).isEqualTo(SeedOutcome.NOT_CONFIGURED);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac14_seed_with_a_weak_password_throws() { // REQ-001 AC-14
        assertThatThrownBy(() -> service.seedAdmin("admin", "weak"))
                .isInstanceOf(InvalidPasswordException.class);
        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac14_seed_with_an_invalid_username_throws() { // REQ-001 AC-14
        assertThatThrownBy(() -> service.seedAdmin("a b", "Adm1nPassw0rd"))
                .isInstanceOf(InvalidUsernameException.class);
    }

    @Test
    void ac14_seed_with_the_store_down_reports_unavailable_and_does_not_throw() { // REQ-001 AC-14
        store.setFailing(true);
        assertThat(service.seedAdmin("admin", "Adm1nPassw0rd")).isEqualTo(SeedOutcome.UNAVAILABLE);
    }

    @Test
    void ac12_seed_conflict_with_an_existing_non_admin_user_is_skipped_and_warned() { // REQ-001 AC-12 (SEC-3)
        store.createIfAbsent(Users.customer("admin"));
        User before = store.peek("admin").orElseThrow();

        try (LogCapture logs = new LogCapture()) {
            assertThat(service.seedAdmin("admin", "Adm1nPassw0rd")).isEqualTo(SeedOutcome.SKIPPED);

            assertThat(store.peek("admin").orElseThrow()).isEqualTo(before);
            assertThat(LogCapture.text(logs.appWarnings())).containsIgnoringCase("conflict");
            assertThat(LogCapture.text(logs.events())).doesNotContain("Adm1nPassw0rd");
        }
    }

    @Test
    void ac12_registering_the_admin_username_gets_taken_error_after_seed() { // REQ-001 AC-12 (SEC-3)
        service.seedAdmin("admin", "Adm1nPassw0rd");
        assertThatThrownBy(() -> service.register(new Credentials("admin", "Passw0rdX")))
                .isInstanceOf(UsernameTakenException.class);
    }

    @Test
    void sec3_register_refuses_the_configured_admin_name_even_when_it_is_free() { // REQ-001 SEC-3
        UserService withAdmin = new UserService(store, hasher, audit, clock,
                new AuthProperties(null, 10, new AuthProperties.Admin("Root.Admin", "")));

        assertThatThrownBy(() -> withAdmin.register(new Credentials("ROOT.admin", "Passw0rdX")))
                .isInstanceOf(UsernameTakenException.class);

        assertThat(store.isEmpty()).isTrue();
    }

    @Test
    void ac6_login_with_a_password_over_72_bytes_fails_without_a_lookup() { // REQ-001 AC-6 (SEC-5)
        clearInvocations(hasher);
        store.setFailing(true);

        assertThatThrownBy(() -> service.login(new Credentials("alice", "a1".repeat(37))))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(bcryptChecks()).isEqualTo(1);
    }

    @Test
    void ac7_login_with_missing_fields_fails_like_any_other_bad_login() { // REQ-001 AC-7
        assertThatThrownBy(() -> service.login(new Credentials(null, "Passw0rdX")))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThatThrownBy(() -> service.login(new Credentials("alice", null)))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    private int bcryptChecks() {
        return (int) mockingDetails(hasher).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("matches")
                        || i.getMethod().getName().equals("matchesDummy"))
                .count();
    }
}
