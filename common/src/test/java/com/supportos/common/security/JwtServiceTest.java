package com.supportos.common.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-definitely-longer-than-32-bytes";
    private final AuthenticatedUser user =
            new AuthenticatedUser(UUID.randomUUID(), "asha@example.com", Role.AGENT);

    @Test
    void issuedTokenRoundTrips() {
        JwtService jwt = new JwtService(SECRET, Duration.ofMinutes(15));

        AuthenticatedUser parsed = jwt.parse(jwt.issueAccessToken(user));

        assertThat(parsed).isEqualTo(user);
        assertThat(parsed.isStaff()).isTrue();
    }

    @Test
    void expiredTokenIsRejected() {
        Instant issuedAt = Instant.parse("2026-01-01T10:00:00Z");
        JwtService issuer = new JwtService(SECRET, Duration.ofMinutes(15), Clock.fixed(issuedAt, ZoneOffset.UTC));
        JwtService verifierLater = new JwtService(SECRET, Duration.ofMinutes(15),
                Clock.fixed(issuedAt.plus(Duration.ofMinutes(16)), ZoneOffset.UTC));

        String token = issuer.issueAccessToken(user);

        assertThatThrownBy(() -> verifierLater.parse(token)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtService other = new JwtService("another-secret-that-is-also-longer-than-32-bytes", Duration.ofMinutes(15));
        JwtService jwt = new JwtService(SECRET, Duration.ofMinutes(15));

        assertThatThrownBy(() -> jwt.parse(other.issueAccessToken(user))).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void garbageTokenIsRejected() {
        JwtService jwt = new JwtService(SECRET, Duration.ofMinutes(15));

        assertThatThrownBy(() -> jwt.parse("not.a.jwt")).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void shortSecretFailsFast() {
        assertThatThrownBy(() -> new JwtService("too-short", Duration.ofMinutes(15)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
