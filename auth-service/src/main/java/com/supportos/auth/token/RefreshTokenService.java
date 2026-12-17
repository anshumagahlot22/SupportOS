package com.supportos.auth.token;

import com.supportos.auth.config.AuthProperties;
import com.supportos.common.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository tokens;
    private final AuthProperties props;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository tokens, AuthProperties props) {
        this.tokens = tokens;
        this.props = props;
        this.clock = Clock.systemUTC();
    }

    public record Issued(String rawToken, UUID tokenId, UUID userId) {
    }

    /** Starts a new token family (a new login). */
    @Transactional
    public Issued startFamily(UUID userId) {
        return issue(userId, UUID.randomUUID(), clock.instant());
    }

    /**
     * Rotates a refresh token. The old token is revoked and linked to its replacement.
     * If a token that was already rotated comes back, someone replayed it, so the whole
     * family is revoked and the user must log in again.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Issued rotate(String rawToken) {
        Instant now = clock.instant();
        RefreshToken current = tokens.findByTokenHashForUpdate(TokenHasher.sha256(rawToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));

        if (current.isRevoked()) {
            int revoked = tokens.revokeFamily(current.getFamilyId(), now);
            log.warn("Refresh token reuse detected for user {}; revoked {} tokens in family {}",
                    current.getUserId(), revoked, current.getFamilyId());
            throw new ApiException(401, "TOKEN_REUSED", "Refresh token was already used. Please log in again.");
        }
        if (current.isExpired(now)) {
            throw new ApiException(401, "TOKEN_EXPIRED", "Refresh token expired. Please log in again.");
        }

        Issued next = issue(current.getUserId(), current.getFamilyId(), now);
        current.revoke(now, next.tokenId());
        return next;
    }

    /** Logout: revokes the family the token belongs to. Unknown tokens are ignored. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void revoke(String rawToken) {
        tokens.findByTokenHashForUpdate(TokenHasher.sha256(rawToken))
                .ifPresent(t -> tokens.revokeFamily(t.getFamilyId(), clock.instant()));
    }

    private Issued issue(UUID userId, UUID familyId, Instant now) {
        String raw = TokenHasher.newRawToken();
        RefreshToken token = tokens.save(new RefreshToken(
                userId, TokenHasher.sha256(raw), familyId, now.plus(props.refreshTokenTtl()), now));
        return new Issued(raw, token.getId(), userId);
    }
}
