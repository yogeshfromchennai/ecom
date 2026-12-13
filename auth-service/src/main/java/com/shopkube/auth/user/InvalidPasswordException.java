package com.shopkube.auth.user;

/** The password breaks BR-2. The message is fixed so input is never echoed (AC-4). */
public class InvalidPasswordException extends RuntimeException {

    public InvalidPasswordException() {
        super("Password must be 8-72 characters and contain a letter and a digit");
    }
}
