package com.eventripple.producer.record;

import com.eventripple.producer.outbox.OutboxStatus;

public record RecordCreatedResponse(
        Long recordId,
        String eventId,
        String source,
        OutboxStatus status
) {
}