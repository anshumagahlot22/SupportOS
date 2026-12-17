package com.supportos.common.security;

import java.util.UUID;

/**
 * Identity extracted from a verified access token.
 */
public record AuthenticatedUser(UUID userId, String email, Role role) {

    public boolean isStaff() {
        return role == Role.AGENT || role == Role.ADMIN;
    }
}
