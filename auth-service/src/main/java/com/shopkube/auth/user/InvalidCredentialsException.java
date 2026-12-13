package com.shopkube.auth.user;

/** Login failed. Deliberately does not say whether the user or the password was wrong (BR-4). */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Invalid username or password");
    }
}
