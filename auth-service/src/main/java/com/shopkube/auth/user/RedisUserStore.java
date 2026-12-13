package com.shopkube.auth.user;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.auth.audit.AuthAudit;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * Users as one JSON string per key {@code auth:user:<username>} (data.md). The 2 s limit on each command is
 * the client's {@code spring.data.redis.timeout}; nothing is retried here, so a slow Redis is not flooded.
 *
 * <p>Redis failures and unreadable stored values become {@link StoreUnavailableException} and a
 * {@code store_error} audit event.
 */
@Repository
public class RedisUserStore implements UserStore {

    private static final String KEY_PREFIX = "auth:user:";

    /** The persisted shape. Unknown fields are ignored so that later optional fields stay compatible. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record StoredUser(String username, String passwordHash, Set<Role> roles, String createdAt) {}

    // Not the application's mapper: the stored format must not change with the web layer's JSON settings.
    private final ObjectMapper json = new ObjectMapper();
    private final StringRedisTemplate redis;
    private final AuthAudit audit;

    public RedisUserStore(StringRedisTemplate redis, AuthAudit audit) {
        this.redis = redis;
        this.audit = audit;
    }

    @Override
    public boolean createIfAbsent(User u) {
        String value = write(u);
        Boolean created;
        try {
            // A single SET NX: no read-then-write, so concurrent registers cannot both win (AC-18).
            created = redis.opsForValue().setIfAbsent(KEY_PREFIX + u.username(), value);
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
        if (created == null) {
            // Only returned inside a pipeline or transaction: the outcome is unknown, so it is not a success.
            throw unavailable(new IllegalStateException("SET NX returned null"));
        }
        return created;
    }

    @Override
    public Optional<User> find(String username) {
        String value;
        try {
            value = redis.opsForValue().get(KEY_PREFIX + username);
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
        return Optional.ofNullable(value).map(stored -> read(username, stored));
    }

    private String write(User u) {
        try {
            return json.writeValueAsString(
                    new StoredUser(u.username(), u.passwordHash(), u.roles(), u.createdAt().toString()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("User could not be serialised");
        }
    }

    private User read(String username, String value) {
        try {
            StoredUser s = json.readValue(value, StoredUser.class);
            requireDocumentedShape(username, s);
            return new User(s.username(), s.passwordHash(), s.roles(), Instant.parse(s.createdAt()));
        } catch (JsonProcessingException | DateTimeParseException e) {
            throw unreadable(e);
        }
    }

    /** The stored name must be the key's, or a misplaced record would sign its reader in as someone else. */
    private void requireDocumentedShape(String username, StoredUser s) {
        if (s == null || !username.equals(s.username()) || s.passwordHash() == null || s.createdAt() == null
                || s.roles() == null || s.roles().isEmpty() || s.roles().contains(null)) {
            throw unreadable(new IllegalStateException("Stored user does not match the documented shape"));
        }
    }

    private StoreUnavailableException unavailable(Exception cause) {
        audit.storeError(cause);
        return new StoreUnavailableException("User store unavailable", cause);
    }

    /** The parser's exception is not chained: its message can quote the stored value, hash included (BR-5). */
    private StoreUnavailableException unreadable(Exception cause) {
        audit.storeError(cause);
        return new StoreUnavailableException("Stored user is unreadable");
    }
}
