package com.eventripple.activityfeed.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Registration payload. Deliberately has no role field so callers can never self-assign ADMIN.
 */
public record RegisterRequest(
        @NotBlank(message = "is required")
        @Email(message = "must be a valid email address")
        @Size(max = 190, message = "must be at most 190 characters")
        String email,

        @NotBlank(message = "is required")
        @Size(max = 128, message = "must be at most 128 characters")
        String displayName,

        @NotBlank(message = "is required")
        String password
) {
    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", displayName=" + displayName + ", password=[REDACTED]]";
    }
}
