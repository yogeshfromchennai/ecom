package com.shopkube.auth.user;

import java.util.Optional;

/** Port to user persistence. Usernames passed in are already normalised (BR-1). */
public interface UserStore {

    /**
     * Atomically creates the user, never overwriting (AC-18).
     *
     * @return true if created, false if the username already exists
     * @throws StoreUnavailableException if the store cannot be reached
     */
    boolean createIfAbsent(User u);

    /**
     * @throws StoreUnavailableException if the store cannot be reached
     */
    Optional<User> find(String username);
}
