package com.shopkube.auth.user;

/** Result of the admin seed (AC-12, AC-14). A rule-breaking credential is an exception, not an outcome. */
public enum SeedOutcome {
    CREATED,
    /** The username already exists; nothing was changed. */
    SKIPPED,
    NOT_CONFIGURED,
    /** The store could not be reached; startup continues without seeding. */
    UNAVAILABLE
}
