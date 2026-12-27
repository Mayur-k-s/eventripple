package com.eventripple.producer.record;

import java.time.Instant;

public record RecordResponse(
        Long id,
        String source,
        String type,
        String actor,
        String actorId,
        String subject,
        String data,
        Instant occurredAt,
        Instant createdAt
) {
}