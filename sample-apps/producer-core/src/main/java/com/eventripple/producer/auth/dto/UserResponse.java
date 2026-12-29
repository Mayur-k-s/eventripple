package com.eventripple.producer.auth.dto;

public record UserResponse(
        Long id,
        String email,
        String displayName
) {
}
