package com.eventripple.activityfeed.auth.dto;

import com.eventripple.activityfeed.auth.entity.UserRole;

public record AuthUserResponse(
        Long id,
        String email,
        String displayName,
        UserRole role
) {
}
