package com.eventripple.hr.config;

import com.eventripple.hr.role.service.HrRoleService;
import com.eventripple.producer.auth.entity.ProducerUser;
import com.eventripple.producer.auth.repository.ProducerUserRepository;
import com.eventripple.producer.auth.service.ProducerPasswordPolicy;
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
import java.util.Locale;

/**
 * Seeds the first HR_ADMIN approver strictly from environment variables (never a default password).
 * If neither email nor password is set, startup continues and every account defaults to EMPLOYEE.
 */
@Component
public class HrApproverBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(HrApproverBootstrapRunner.class);

    private final ProducerUserRepository userRepository;
    private final HrRoleService roleService;
    private final PasswordEncoder passwordEncoder;
    private final ProducerPasswordPolicy passwordPolicy;
    private final HrProperties properties;
    private final Clock clock;

    public HrApproverBootstrapRunner(
            ProducerUserRepository userRepository,
            HrRoleService roleService,
            PasswordEncoder passwordEncoder,
            ProducerPasswordPolicy passwordPolicy,
            HrProperties properties,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.roleService = roleService;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        HrProperties.BootstrapApprover cfg = properties.getBootstrapApprover();
        String email = cfg.getEmail() == null ? "" : cfg.getEmail().trim().toLowerCase(Locale.ROOT);
        String password = cfg.getPassword();

        boolean hasEmail = !email.isEmpty();
        boolean hasPassword = password != null && !password.isBlank();
        if (!hasEmail && !hasPassword) {
            return;
        }
        if (hasEmail != hasPassword) {
            throw new IllegalStateException(
                    "Both HR_APPROVER_BOOTSTRAP_EMAIL and HR_APPROVER_BOOTSTRAP_PASSWORD must be set together"
            );
        }
        passwordPolicy.validate(password);

        ProducerUser user = userRepository.findByEmail(email).orElseGet(() -> {
            String displayName = (cfg.getName() == null || cfg.getName().isBlank())
                    ? "HR Approver"
                    : cfg.getName().trim();
            ProducerUser created = new ProducerUser(
                    email,
                    displayName,
                    passwordEncoder.encode(password),
                    Instant.now(clock).truncatedTo(ChronoUnit.MILLIS)
            );
            log.info("Bootstrapped HR_ADMIN user for email={}", email);
            return userRepository.saveAndFlush(created);
        });

        roleService.ensureApproverRole(user.getId());
    }
}
