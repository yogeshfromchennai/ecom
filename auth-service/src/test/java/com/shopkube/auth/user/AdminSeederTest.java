package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
    void ac14_a_rule_breaking_credential_stops_startup() { // REQ-001 AC-14
        when(users.seedAdmin("root", "Adm1nPassw0rd")).thenThrow(new InvalidPasswordException());

        assertThatThrownBy(() -> seeder.run(new DefaultApplicationArguments()))
                .isInstanceOf(InvalidPasswordException.class);
    }
}
