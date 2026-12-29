package com.eventripple.activityfeed.auth.service;

import com.eventripple.activityfeed.auth.dto.AuthResponse;
import com.eventripple.activityfeed.auth.dto.AuthUserResponse;
import com.eventripple.activityfeed.auth.dto.LoginRequest;
import com.eventripple.activityfeed.auth.dto.RegisterRequest;
import com.eventripple.activityfeed.auth.entity.AppUser;
import com.eventripple.activityfeed.auth.entity.UserRole;
import com.eventripple.activityfeed.auth.repository.AppUserRepository;
import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.InvalidCredentialsException;
import com.eventripple.activityfeed.common.MysqlErrors;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

@Service
public class AuthService {

    static final String INVALID_CREDENTIALS_MESSAGE = "Invalid email or password.";
    private static final String EMAIL_UNIQUE_KEY = "uq_app_user_email";

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final JwtTokenIssuer jwtTokenIssuer;
    private final AuthRateLimitService rateLimitService;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(
            AppUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicy passwordPolicy,
            JwtTokenIssuer jwtTokenIssuer,
            AuthRateLimitService rateLimitService,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.jwtTokenIssuer = jwtTokenIssuer;
        this.rateLimitService = rateLimitService;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("eventripple-dummy-password-for-timing");
    }

    @Transactional
    public AuthResponse register(RegisterRequest request, String clientIp) {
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
            throw new ConflictException("An account with this email already exists.");
        }

        AppUser user = new AppUser(
                email,
                displayName,
                passwordEncoder.encode(request.password()),
                UserRole.USER,
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS)
        );
        AppUser saved;
        try {
            saved = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (MysqlErrors.hasDuplicateKey(ex, EMAIL_UNIQUE_KEY)) {
                throw new ConflictException("An account with this email already exists.");
            }
            throw ex;
        }
        JwtTokenIssuer.IssuedToken issued = jwtTokenIssuer.issue(saved);
        return new AuthResponse(issued.accessToken(), issued.expiresAt(), toUserResponse(saved));
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request, String clientIp) {
        String email = normalizeEmail(request.email());
        String ipKey = "login-ip:" + normalizeIp(clientIp);
        String emailKey = "login-email:" + email;

        rateLimitService.checkAllowed(ipKey);
        rateLimitService.checkAllowed(emailKey);

        AppUser user = userRepository.findByEmail(email).orElse(null);
        String hashToCheck = user == null ? dummyHash : user.getPasswordHash();
        boolean matches = passwordEncoder.matches(request.password(), hashToCheck);

        if (user == null || !matches) {
            rateLimitService.recordAttempt(ipKey);
            rateLimitService.recordAttempt(emailKey);
            throw new InvalidCredentialsException(INVALID_CREDENTIALS_MESSAGE);
        }

        rateLimitService.reset(emailKey);
        JwtTokenIssuer.IssuedToken issued = jwtTokenIssuer.issue(user);
        return new AuthResponse(issued.accessToken(), issued.expiresAt(), toUserResponse(user));
    }

    @Transactional(readOnly = true)
    public AuthUserResponse getCurrentUser(String email) {
        String normalized = normalizeEmail(email);
        AppUser user = userRepository.findByEmail(normalized)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return toUserResponse(user);
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeIp(String ip) {
        return (ip == null || ip.isBlank()) ? "unknown" : ip.trim();
    }

    private AuthUserResponse toUserResponse(AppUser user) {
        return new AuthUserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getRole());
    }
}
