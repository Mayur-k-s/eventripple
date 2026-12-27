package com.eventripple.producer.outbox;

import java.time.Instant;

public record OutboxResponse(
        Long id,
        Long recordId,
        String eventId,
        OutboxStatus status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant sentAt,
        Instant createdAt
) {
}