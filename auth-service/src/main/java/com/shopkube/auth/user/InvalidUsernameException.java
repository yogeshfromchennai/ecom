package com.shopkube.auth.user;

/** The username breaks BR-1. The message is fixed so input is never echoed (AC-5). */
public class InvalidUsernameException extends RuntimeException {

    public InvalidUsernameException() {
        super("Username must be 3-32 characters: letters, digits, . _ -");
    }
}
