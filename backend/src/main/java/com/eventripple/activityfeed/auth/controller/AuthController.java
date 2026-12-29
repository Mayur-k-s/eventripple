package com.eventripple.activityfeed.auth.controller;

import com.eventripple.activityfeed.auth.dto.AuthResponse;
import com.eventripple.activityfeed.auth.dto.AuthUserResponse;
import com.eventripple.activityfeed.auth.dto.LoginRequest;
import com.eventripple.activityfeed.auth.dto.RegisterRequest;
import com.eventripple.activityfeed.auth.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Register, login, and profile endpoints issuing 1-hour HS256 JWTs")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a USER account", description = "Always creates a USER account (never ADMIN) and returns a 1-hour JWT.")
    public ResponseEntity<AuthResponse> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest servletRequest
    ) {
        AuthResponse response = authService.register(request, servletRequest.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    @Operation(summary = "Sign in with email and password", description = "Returns a 1-hour HS256 JWT. Logout clears the browser session only and does not revoke an issued token.")
    public AuthResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest
    ) {
        return authService.login(request, servletRequest.getRemoteAddr());
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated user")
    public AuthUserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return authService.getCurrentUser(jwt.getSubject());
    }
}
