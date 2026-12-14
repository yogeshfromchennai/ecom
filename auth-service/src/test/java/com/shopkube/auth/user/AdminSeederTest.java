package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopkube.auth.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class AdminSeederTest {

    private final UserService users = mock(UserService.class);
    private final AdminSeeder seeder = new AdminSeeder(users,
            new AuthProperties(null, 10, new AuthProperties.Admin("root", "Adm1nPassw0rd")));

    @Test
    void ac12_passes_the_configured_credentials_to_the_seed() { // REQ-001 AC-12
        seeder.run(new DefaultApplicationArguments());

        verify(users).seedAdmin("root", "Adm1nPassw0rd");
    }

    @Test
    void ac14_an_unavailable_store_does_not_stop_startup() { // REQ-001 AC-14
        when(users.seedAdmin("root", "Adm1nPassw0rd")).thenReturn(SeedOutcome.UNAVAILABLE);

        assertThatCode(() -> seeder.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
    }

    @Test
    void ac12_retries_an_unavailable_seed_until_the_store_answers() { // REQ-001 AC-12
        when(users.seedAdmin("root", "Adm1nPassw0rd"))
                .thenReturn(SeedOutcome.UNAVAILABLE, SeedOutcome.UNAVAILABLE, SeedOutcome.CREATED);

        seeder.run(new DefaultApplicationArguments());
        for (int i = 0; i < 5; i++) {
            seeder.retryPendingSeed();
        }

        verify(users, times(3)).seedAdmin("root", "Adm1nPassw0rd");
    }

    @Test
    void ac12_does_not_retry_a_finished_seed() { // REQ-001 AC-12
        when(users.seedAdmin("root", "Adm1nPassw0rd")).thenReturn(SeedOutcome.SKIPPED);

        seeder.run(new DefaultApplicationArguments());
        seeder.retryPendingSeed();

        verify(users).seedAdmin("root", "Adm1nPassw0rd");
    }

    @Test
    void ac12_does_not_seed_from_the_schedule_before_startup_has_tried() { // REQ-001 AC-12
        seeder.retryPendingSeed();

        verifyNoInteractions(users);
    }

    @Test
    void ac14_a_rule_breaking_credential_stops_startup() { // REQ-001 AC-14
        when(users.seedAdmin("root", "Adm1nPassw0rd")).thenThrow(new InvalidPasswordException());

        assertThatThrownBy(() -> seeder.run(new DefaultApplicationArguments()))
                .isInstanceOf(InvalidPasswordException.class);
    }
}
