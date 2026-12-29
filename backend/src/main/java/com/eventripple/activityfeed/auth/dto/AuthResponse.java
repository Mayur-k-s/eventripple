package com.eventripple.activityfeed.auth.dto;

import java.time.Instant;

public record AuthResponse(
        String accessToken,
        Instant expiresAt,
        AuthUserResponse user
) {
    @Override
    public String toString() {
        return "AuthResponse[accessToken=[REDACTED], expiresAt=" + expiresAt + ", user=" + user + "]";
    }
}
