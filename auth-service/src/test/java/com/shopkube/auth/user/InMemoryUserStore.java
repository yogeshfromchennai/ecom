package com.shopkube.auth.user;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Test fake for the UserStore port (lld.md Test design): putIfAbsent semantics, switchable failure. */
public class InMemoryUserStore implements UserStore {

    private final Map<String, User> users = new ConcurrentHashMap<>();
    private volatile boolean failing;

    @Override
    public boolean createIfAbsent(User u) {
        failIfNeeded();
        return users.putIfAbsent(u.username(), u) == null;
    }

    @Override
    public Optional<User> find(String username) {
        failIfNeeded();
        return Optional.ofNullable(users.get(username));
    }

    /** Direct read that bypasses the failure switch, for assertions. */
    public Optional<User> peek(String username) {
        return Optional.ofNullable(users.get(username));
    }

    public int size() {
        return users.size();
    }

    public boolean isEmpty() {
        return users.isEmpty();
    }

    public void clear() {
        users.clear();
        failing = false;
    }

    public void setFailing(boolean failing) {
        this.failing = failing;
    }

    private void failIfNeeded() {
        if (failing) {
            throw new StoreUnavailableException("simulated store outage");
        }
    }
}
