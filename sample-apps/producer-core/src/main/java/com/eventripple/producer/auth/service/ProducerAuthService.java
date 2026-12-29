package com.eventripple.producer.auth.service;

import com.eventripple.producer.auth.dto.LoginRequest;
import com.eventripple.producer.auth.dto.RegisterRequest;
import com.eventripple.producer.auth.dto.UserResponse;
import com.eventripple.producer.auth.entity.ProducerUser;
import com.eventripple.producer.auth.repository.ProducerUserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

@Service
public class ProducerAuthService {

    static final String INVALID_CREDENTIALS_MESSAGE = "Invalid email or password.";

    private final ProducerUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final ProducerPasswordPolicy passwordPolicy;
    private final ProducerRateLimitService rateLimitService;
    private final Clock clock;
    private final String dummyHash;

    public ProducerAuthService(
            ProducerUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            ProducerPasswordPolicy passwordPolicy,
            ProducerRateLimitService rateLimitService,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.rateLimitService = rateLimitService;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("eventripple-producer-dummy-password");
    }

    @Transactional
    public UserResponse register(RegisterRequest request, String clientIp) {
        String rateKey = "register:" + normalizeIp(clientIp);
        rateLimitService.checkAllowed(rateKey);
        rateLimitService.recordAttempt(rateKey);

        passwordPolicy.validate(request.password());
        String email = normalizeEmail(request.email());
        String displayName = request.displayName().trim();
        if (displayName.isEmpty()) {
            throw new IllegalArgumentException("Display name is required");
        }
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateAccountException("An account with this email already exists.");
        }

        ProducerUser user = new ProducerUser(
                email,
                displayName,
                passwordEncoder.encode(request.password()),
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS)
        );
        try {
            ProducerUser saved = userRepository.saveAndFlush(user);
            return toResponse(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateAccountException("An account with this email already exists.");
        }
    }

    @Transactional(readOnly = true)
    public UserResponse login(LoginRequest request, String clientIp) {
        String email = normalizeEmail(request.email());
        String ipKey = "login-ip:" + normalizeIp(clientIp);
        String emailKey = "login-email:" + email;

        rateLimitService.checkAllowed(ipKey);
        rateLimitService.checkAllowed(emailKey);

        ProducerUser user = userRepository.findByEmail(email).orElse(null);
        String hash = user == null ? dummyHash : user.getPasswordHash();
        boolean matches = passwordEncoder.matches(request.password(), hash);

        if (user == null || !matches) {
            rateLimitService.recordAttempt(ipKey);
            rateLimitService.recordAttempt(emailKey);
            throw new InvalidCredentialsException(INVALID_CREDENTIALS_MESSAGE);
        }

        rateLimitService.reset(emailKey);
        return toResponse(user);
    }

    @Transactional(readOnly = true)
    public UserResponse getByEmail(String email) {
        ProducerUser user = userRepository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new InvalidCredentialsException("Authentication required"));
        return toResponse(user);
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeIp(String ip) {
        return (ip == null || ip.isBlank()) ? "unknown" : ip.trim();
    }

    private UserResponse toResponse(ProducerUser user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName());
    }

    public static class DuplicateAccountException extends RuntimeException {
        public DuplicateAccountException(String message) {
            super(message);
        }
    }

    public static class InvalidCredentialsException extends RuntimeException {
        public InvalidCredentialsException(String message) {
            super(message);
        }
    }
}
