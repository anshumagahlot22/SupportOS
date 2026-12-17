package com.supportos.auth.api;

import com.supportos.auth.api.AuthDtos.AuthResponse;
import com.supportos.auth.api.AuthDtos.CreateStaffRequest;
import com.supportos.auth.api.AuthDtos.LoginRequest;
import com.supportos.auth.api.AuthDtos.RegisterRequest;
import com.supportos.auth.api.AuthDtos.UserResponse;
import com.supportos.auth.token.RefreshTokenService;
import com.supportos.auth.user.AppUser;
import com.supportos.auth.user.AppUserRepository;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.common.web.ApiException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AuthService {

    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokens;
    /** Compared against when the email is unknown, so both failure paths cost the same time. */
    private final String dummyHash;

    public AuthService(AppUserRepository users, PasswordEncoder encoder, JwtService jwtService,
                       RefreshTokenService refreshTokens) {
        this.users = users;
        this.encoder = encoder;
        this.jwtService = jwtService;
        this.refreshTokens = refreshTokens;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        AppUser user = createUser(req.email(), req.password(), req.fullName(), Role.CUSTOMER);
        return tokensFor(user);
    }

    @Transactional
    public UserResponse createStaff(CreateStaffRequest req) {
        if (req.role() == Role.CUSTOMER) {
            throw new ApiException(400, "INVALID_ROLE", "Use self-registration for customer accounts");
        }
        return UserResponse.from(createUser(req.email(), req.password(), req.fullName(), req.role()));
    }

    @Transactional
    public AuthResponse login(LoginRequest req) {
        AppUser user = users.findByEmail(normalize(req.email())).orElse(null);
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        boolean matches = encoder.matches(req.password(), hash);
        if (user == null || !matches || !user.isEnabled()) {
            throw new ApiException(401, "BAD_CREDENTIALS", "Email or password is incorrect");
        }
        return tokensFor(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse refresh(String refreshToken) {
        RefreshTokenService.Issued next = refreshTokens.rotate(refreshToken);
        AppUser user = users.findById(next.userId())
                .filter(AppUser::isEnabled)
                .orElseThrow(() -> ApiException.unauthorized("Account is disabled"));
        return response(user, next.rawToken());
    }

    @Transactional
    public void logout(String refreshToken) {
        refreshTokens.revoke(refreshToken);
    }

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        return users.findById(userId).map(UserResponse::from).orElseThrow(() -> ApiException.notFound("User"));
    }

    private AppUser createUser(String email, String password, String fullName, Role role) {
        String normalized = normalize(email);
        if (users.existsByEmail(normalized)) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        try {
            return users.saveAndFlush(new AppUser(normalized, encoder.encode(password), fullName.trim(), role));
        } catch (DataIntegrityViolationException e) {
            // Two concurrent sign-ups with the same email: the unique constraint decides.
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
    }

    private AuthResponse tokensFor(AppUser user) {
        return response(user, refreshTokens.startFamily(user.getId()).rawToken());
    }

    private AuthResponse response(AppUser user, String refreshToken) {
        String access = jwtService.issueAccessToken(
                new AuthenticatedUser(user.getId(), user.getEmail(), user.getRole()));
        return new AuthResponse(access, refreshToken, "Bearer", jwtService.accessTokenTtl().toSeconds(),
                UserResponse.from(user));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase();
    }
}
