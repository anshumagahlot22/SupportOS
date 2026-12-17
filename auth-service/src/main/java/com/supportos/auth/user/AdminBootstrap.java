package com.supportos.auth.user;

import com.supportos.auth.config.AuthProperties;
import com.supportos.common.security.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Creates the first admin from environment variables when no admin exists yet.
 * Credentials never live in a migration or in source control.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final AuthProperties props;

    public AdminBootstrap(AppUserRepository users, PasswordEncoder encoder, AuthProperties props) {
        this.users = users;
        this.encoder = encoder;
        this.props = props;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!StringUtils.hasText(props.bootstrapAdminEmail()) || !StringUtils.hasText(props.bootstrapAdminPassword())) {
            return;
        }
        if (users.existsByRole(Role.ADMIN)) {
            return;
        }
        String email = props.bootstrapAdminEmail().trim().toLowerCase();
        users.save(new AppUser(email, encoder.encode(props.bootstrapAdminPassword()), "Administrator", Role.ADMIN));
        log.info("Created bootstrap admin account {}", email);
    }
}
