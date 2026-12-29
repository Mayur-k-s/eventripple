package com.eventripple.producer.auth.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class ProducerPasswordPolicy {

    public static final int MIN_BYTES = 8;
    public static final int MAX_BYTES = 72;

    public void validate(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Password is required");
        }
        int byteLength = rawPassword.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength < MIN_BYTES || byteLength > MAX_BYTES) {
            throw new IllegalArgumentException("Password must be between 8 and 72 bytes");
        }
    }
}
