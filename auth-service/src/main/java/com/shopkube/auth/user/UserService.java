package com.shopkube.auth.user;

import com.shopkube.auth.AuthProperties;
import com.shopkube.auth.audit.AuthAudit;
import java.time.Clock;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Registration, login and the admin seed. Knows nothing about HTTP. */
@Service
public class UserService {

    private final UserStore store;
    private final PasswordHasher hasher;
    private final AuthAudit audit;
    private final Clock clock;
    /** Normalised {@code ADMIN_USERNAME}, or null when none is configured. */
    private final String reservedUsername;

    public UserService(UserStore store, PasswordHasher hasher, AuthAudit audit, Clock clock,
            AuthProperties properties) {
        this.store = store;
        this.hasher = hasher;
        this.audit = audit;
        this.clock = clock;
        String admin = properties.admin().username();
        this.reservedUsername = admin.isBlank() ? null : CredentialRules.normalise(admin);
    }

    /**
     * Creates a {@code CUSTOMER} account (BR-3).
     *
     * @throws InvalidUsernameException if the username breaks BR-1
     * @throws InvalidPasswordException if the password breaks BR-2
     * @throws UsernameTakenException if the name exists or is reserved for the admin (SEC-3)
     * @throws StoreUnavailableException if the store cannot be reached
     */
    public UserView register(Credentials credentials) {
        String username = CredentialRules.normalise(credentials.username());
        try {
            CredentialRules.requireValidUsername(username);
            CredentialRules.requireValidPassword(credentials.password());
        } catch (InvalidUsernameException | InvalidPasswordException e) {
            audit.registerRejected(username);
            throw e;
        }
        // Hashed before the reserved-name check, so that name does not answer faster than any taken one.
        User user = newUser(username, credentials.password(), Role.CUSTOMER);
        if (username.equals(reservedUsername) || !store.createIfAbsent(user)) {
            audit.registerConflict(username);
            throw new UsernameTakenException();
        }
        audit.registerSucceeded(username);
        return new UserView(username, user.roles().stream().map(Role::name).toList());
    }

    /**
     * Every failure throws the same exception after exactly one BCrypt verification (BR-4, SEC-5). The caller
     * rejects a missing field as a bad request beforehand; here it is just another failed login.
     *
     * @throws InvalidCredentialsException if the credentials do not match an account
     * @throws StoreUnavailableException if the store cannot be reached
     */
    public User login(Credentials credentials) {
        String username = CredentialRules.normalise(credentials.username());
        String password = credentials.password();
        User user = null;
        // A name or password that could never have been registered is not looked up.
        if (CredentialRules.isValidUsername(username) && password != null && CredentialRules.fitsBcrypt(password)) {
            user = store.find(username).orElse(null);
        }
        boolean matched = false;
        if (user == null) {
            hasher.matchesDummy();
        } else {
            matched = hasher.matches(password, user.passwordHash());
        }
        if (!matched) {
            audit.loginFailed(username);
            throw new InvalidCredentialsException();
        }
        audit.loginSucceeded(username);
        return user;
    }

    /**
     * Creates the admin account if its name is free; an existing account is never changed (AC-12).
     *
     * @throws InvalidUsernameException if the configured username breaks BR-1 (AC-14)
     * @throws InvalidPasswordException if the configured password breaks BR-2 (AC-14)
     */
    public SeedOutcome seedAdmin(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            audit.adminSeed(AuthAudit.AdminSeed.NOT_CONFIGURED);
            return SeedOutcome.NOT_CONFIGURED;
        }
        String name = CredentialRules.normalise(username);
        try {
            CredentialRules.requireValidUsername(name);
            CredentialRules.requireValidPassword(password);
        } catch (InvalidUsernameException | InvalidPasswordException e) {
            audit.adminSeed(AuthAudit.AdminSeed.FAILED);
            throw e;
        }
        try {
            if (store.createIfAbsent(newUser(name, password, Role.ADMIN))) {
                audit.adminSeed(AuthAudit.AdminSeed.CREATED);
                return SeedOutcome.CREATED;
            }
            boolean isAdmin = store.find(name).map(u -> u.roles().contains(Role.ADMIN)).orElse(false);
            // A non-admin holding the admin's name needs an operator: it is warned about, never promoted (SEC-3).
            audit.adminSeed(isAdmin ? AuthAudit.AdminSeed.SKIPPED : AuthAudit.AdminSeed.CONFLICT);
            return SeedOutcome.SKIPPED;
        } catch (StoreUnavailableException e) {
            audit.adminSeed(AuthAudit.AdminSeed.FAILED);
            return SeedOutcome.UNAVAILABLE;
        }
    }

    private User newUser(String username, String password, Role role) {
        return new User(username, hasher.hash(password), Set.of(role), clock.instant());
    }
}
