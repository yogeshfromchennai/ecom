package com.shopkube.auth.user;

/** The username already exists, compared case-insensitively (AC-3). */
public class UsernameTakenException extends RuntimeException {

    public UsernameTakenException() {
        super("Username already taken");
    }
}
