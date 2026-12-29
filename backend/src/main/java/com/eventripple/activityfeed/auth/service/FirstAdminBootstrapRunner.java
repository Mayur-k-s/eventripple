package com.eventripple.activityfeed.auth.service;

import com.eventripple.activityfeed.auth.entity.AppUser;
import com.eventripple.activityfeed.auth.entity.UserRole;
import com.eventripple.activityfeed.auth.repository.AppUserRepository;
import com.eventripple.activityfeed.config.SecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Seeds the first ADMIN account strictly from environment variables (never with a default password).
 */
@Component
public class FirstAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FirstAdminBootstrapRunner.class);

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final SecurityProperties properties;
    private final Clock clock;

    public FirstAdminBootstrapRunner(
            AppUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicy passwordPolicy,
            SecurityProperties properties,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String email = AuthService.normalizeEmail(properties.getBootstrapAdminEmail());
        String password = properties.getBootstrapAdminPassword();

        boolean hasEmail = !email.isEmpty();
        boolean hasPassword = password != null && !password.isBlank();
        if (!hasEmail && !hasPassword) {
            return;
        }
        if (hasEmail != hasPassword) {
            throw new IllegalStateException(
                    "Both ADMIN_BOOTSTRAP_EMAIL and ADMIN_BOOTSTRAP_PASSWORD must be set together"
            );
        }
        passwordPolicy.validate(password);

        if (userRepository.existsByEmail(email)) {
            return;
        }
        AppUser admin = new AppUser(
                email,
                properties.getBootstrapAdminName().trim(),
                passwordEncoder.encode(password),
                UserRole.ADMIN,
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS)
        );
        userRepository.saveAndFlush(admin);
        log.info("Bootstrapped initial ADMIN account for email={}", email);
    }
}
