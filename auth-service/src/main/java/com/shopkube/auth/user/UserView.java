package com.shopkube.auth.user;

import java.util.List;

/** What may be shown about an account: never the hash (BR-5). Role names carry no {@code ROLE_} prefix. */
public record UserView(String username, List<String> roles) {

    public UserView {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "UserView[username=<redacted>, roles=" + roles + "]";
    }
}
