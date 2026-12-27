package com.eventripple.producer.record.dto;

import com.eventripple.producer.outbox.entity.OutboxStatus;

public record RecordCreatedResponse(
        Long recordId,
        String eventId,
        String source,
        OutboxStatus status
) {
}