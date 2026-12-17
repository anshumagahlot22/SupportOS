package com.supportos.common.security;

/**
 * Platform roles. Kept in common so every service maps the same claim values.
 */
public enum Role {
    CUSTOMER,
    AGENT,
    ADMIN;

    public String authority() {
        return "ROLE_" + name();
    }
}
