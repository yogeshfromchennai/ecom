package com.shopkube.auth.user;

/** Roles a user can hold. Registration only ever assigns {@code CUSTOMER} (BR-3). */
public enum Role {
    CUSTOMER,
    ADMIN
}
