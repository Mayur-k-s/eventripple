package com.eventripple.activityfeed.auth.service;

import com.eventripple.activityfeed.auth.dto.AuthResponse;
import com.eventripple.activityfeed.auth.dto.LoginRequest;
import com.eventripple.activityfeed.auth.dto.RegisterRequest;
import com.eventripple.activityfeed.auth.entity.AppUser;
import com.eventripple.activityfeed.auth.entity.UserRole;
import com.eventripple.activityfeed.auth.repository.AppUserRepository;
import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.InvalidCredentialsException;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.common.TooManyRequestsException;
import com.eventripple.activityfeed.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private final Instant now = Instant.parse("2026-12-29T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private final PasswordPolicy passwordPolicy = new PasswordPolicy();

    @Test
    void passwordPolicyEnforces8To72Utf8Bytes() {
        assertThatThrownBy(() -> passwordPolicy.validate(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> passwordPolicy.validate("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> passwordPolicy.validate("short7!")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> passwordPolicy.validate("a".repeat(73))).isInstanceOf(IllegalArgumentException.class);
        // 19 4-byte emoji = 76 UTF-8 bytes even though length is 38 chars.
        assertThatThrownBy(() -> passwordPolicy.validate("🔐".repeat(19))).isInstanceOf(IllegalArgumentException.class);

        passwordPolicy.validate("12345678");
        passwordPolicy.validate("a".repeat(72));
    }

    @Test
    void registerAlwaysCreatesUserRedactsToStringAndHandlesDuplicates() {
        AppUserRepository repo = mock(AppUserRepository.class);
        JwtTokenIssuer issuer = mock(JwtTokenIssuer.class);
        SecurityProperties props = new SecurityProperties();
        props.setAuthMaxFailuresPerWindow(2);
        props.setAuthWindowSeconds(60);
        AuthRateLimitService limiter = new AuthRateLimitService(props, clock);
        AuthService service = new AuthService(repo, passwordEncoder, passwordPolicy, issuer, limiter, clock);

        RegisterRequest req = new RegisterRequest("  Asha@Example.com ", "  Asha Rao ", "strong-pass-1");
        assertThat(req.toString()).doesNotContain("strong-pass-1").contains("[REDACTED]");
        assertThat(new LoginRequest("a@b.com", "secret-pw").toString()).doesNotContain("secret-pw").contains("[REDACTED]");

        when(repo.existsByEmail("asha@example.com")).thenReturn(false);
        when(repo.saveAndFlush(any(AppUser.class))).thenAnswer(inv -> {
            AppUser u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", 1L);
            return u;
        });
        when(issuer.issue(any())).thenReturn(new JwtTokenIssuer.IssuedToken("jwt-token", now.plusSeconds(3600)));

        AuthResponse res = service.register(req, "10.0.0.1");
        assertThat(res.toString()).doesNotContain("jwt-token").contains("[REDACTED]");
        assertThat(res.user().email()).isEqualTo("asha@example.com");
        assertThat(res.user().displayName()).isEqualTo("Asha Rao");
        assertThat(res.user().role()).isEqualTo(UserRole.USER);

        // Blank displayName rejected.
        assertThatThrownBy(() -> service.register(new RegisterRequest("b@example.com", "   ", "strong-pass-1"), "10.0.0.2"))
                .isInstanceOf(IllegalArgumentException.class);

        // Duplicate email via existsByEmail -> 409.
        when(repo.existsByEmail("asha@example.com")).thenReturn(true);
        assertThatThrownBy(() -> service.register(req, "10.0.0.3")).isInstanceOf(ConflictException.class);

        // Duplicate email via unique constraint race -> 409.
        when(repo.existsByEmail("race@example.com")).thenReturn(false);
        SQLException dupKey = new SQLException("Duplicate entry for 'app_user.uq_app_user_email'", "23000", 1062);
        when(repo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup", dupKey));
        assertThatThrownBy(() -> service.register(new RegisterRequest("race@example.com", "Race", "strong-pass-1"), "10.0.0.4"))
                .isInstanceOf(ConflictException.class);

        // Non-matching integrity exception rethrown.
        org.mockito.Mockito.doThrow(new DataIntegrityViolationException("other"))
                .when(repo).saveAndFlush(any());
        assertThatThrownBy(() -> service.register(new RegisterRequest("race@example.com", "Race", "strong-pass-1"), "10.0.0.5"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void loginUsesSameErrorForUnknownAndWrongPasswordAndRateLimits() {
        AppUserRepository repo = mock(AppUserRepository.class);
        JwtTokenIssuer issuer = mock(JwtTokenIssuer.class);
        SecurityProperties props = new SecurityProperties();
        props.setAuthMaxFailuresPerWindow(2);
        props.setAuthWindowSeconds(60);
        AuthRateLimitService limiter = new AuthRateLimitService(props, clock);
        AuthService service = new AuthService(repo, passwordEncoder, passwordPolicy, issuer, limiter, clock);

        AppUser existing = new AppUser(
                "asha@example.com",
                "Asha",
                passwordEncoder.encode("correct-password"),
                UserRole.USER,
                now
        );
        ReflectionTestUtils.setField(existing, "id", 5L);

        when(repo.findByEmail("missing@example.com")).thenReturn(Optional.empty());
        when(repo.findByEmail("asha@example.com")).thenReturn(Optional.of(existing));
        when(issuer.issue(existing)).thenReturn(new JwtTokenIssuer.IssuedToken("tok", now.plusSeconds(3600)));

        assertThatThrownBy(() -> service.login(new LoginRequest("missing@example.com", "wrong-pass"), "1.1.1.1"))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password.");

        assertThatThrownBy(() -> service.login(new LoginRequest("asha@example.com", "wrong-pass"), "1.1.1.1"))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password.");

        // Third attempt from same IP -> 429 rate limited.
        assertThatThrownBy(() -> service.login(new LoginRequest("asha@example.com", "correct-password"), "1.1.1.1"))
                .isInstanceOf(TooManyRequestsException.class);

        // Different IP succeeds and resets email counter.
        AuthResponse ok = service.login(new LoginRequest("ASHA@example.com", "correct-password"), "2.2.2.2");
        assertThat(ok.accessToken()).isEqualTo("tok");
        assertThat(service.getCurrentUser("asha@example.com").displayName()).isEqualTo("Asha");
        assertThatThrownBy(() -> service.getCurrentUser("none@example.com"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void bootstrapAdminRunnerRequiresBothEnvVarsAndIsIdempotent() {
        AppUserRepository repo = mock(AppUserRepository.class);
        SecurityProperties props = new SecurityProperties();
        FirstAdminBootstrapRunner runner = new FirstAdminBootstrapRunner(
                repo, passwordEncoder, passwordPolicy, props, clock);

        // Neither set -> no-op.
        runner.run(new DefaultApplicationArguments());
        verify(repo, never()).saveAndFlush(any());

        // Only email set -> fails loudly.
        props.setBootstrapAdminEmail("admin@example.com");
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);

        // Both set, user does not exist -> creates ADMIN.
        props.setBootstrapAdminPassword("admin-secret-pw");
        props.setBootstrapAdminName("  ");
        when(repo.existsByEmail("admin@example.com")).thenReturn(false);
        runner.run(new DefaultApplicationArguments());
        verify(repo).saveAndFlush(any(AppUser.class));

        // Already exists -> no-op.
        when(repo.existsByEmail("admin@example.com")).thenReturn(true);
        runner.run(new DefaultApplicationArguments());
        verify(repo).saveAndFlush(any(AppUser.class));

        // Only password set (blank email) -> fails loudly.
        props.setBootstrapAdminEmail(null);
        props.setBootstrapAdminPassword("admin-secret-pw");
        props.setBootstrapAdminName(null);
        props.setCorsAllowedOrigins(null);
        assertThat(props.getBootstrapAdminEmail()).isEmpty();
        assertThat(props.getBootstrapAdminName()).isEqualTo("Admin");
        assertThat(props.getCorsAllowedOrigins()).isEmpty();
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);
        props.setBootstrapAdminPassword(null);
        assertThat(props.getBootstrapAdminPassword()).isEmpty();
    }

    @Test
    void rateLimiterPrunesExpiredAttemptsAndEvictsStaleKeysAboveCap() {
        SecurityProperties props = new SecurityProperties();
        props.setAuthMaxFailuresPerWindow(2);
        props.setAuthWindowSeconds(60);

        Instant[] current = {now};
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return current[0];
            }
        };

        AuthRateLimitService limiter = new AuthRateLimitService(props, mutableClock);
        limiter.recordAttempt("ip:1");
        limiter.recordAttempt("ip:1");
        assertThatThrownBy(() -> limiter.checkAllowed("ip:1"))
                .isInstanceOf(TooManyRequestsException.class);

        // Advance past window -> expired entries pruned and request allowed again.
        current[0] = now.plusSeconds(61);
        limiter.checkAllowed("ip:1");

        // Exceed MAX_TRACKED_KEYS (10_000) and verify stale-key pruning runs cleanly.
        for (int i = 0; i < 10_001; i++) {
            limiter.recordAttempt("stale:" + i);
        }
        current[0] = now.plusSeconds(122);
        limiter.recordAttempt("fresh-key");
        limiter.checkAllowed("fresh-key");

        // Blank/null IP and email normalization in AuthService.
        assertThat(AuthService.normalizeEmail(null)).isEmpty();
        AppUserRepository repo = mock(AppUserRepository.class);
        JwtTokenIssuer issuer = mock(JwtTokenIssuer.class);
        AuthService service = new AuthService(repo, passwordEncoder, passwordPolicy, issuer, limiter, mutableClock);
        when(repo.findByEmail("x@example.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.login(new LoginRequest("x@example.com", "bad-pass"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThatThrownBy(() -> service.login(new LoginRequest("x@example.com", "bad-pass"), "   "))
                .isInstanceOf(InvalidCredentialsException.class);
    }
}
