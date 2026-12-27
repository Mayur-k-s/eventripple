package com.eventripple.producer.outbox.mapper;

import com.eventripple.producer.outbox.dto.OutboxResponse;
import com.eventripple.producer.outbox.entity.ProducerOutboxEntry;
import org.springframework.stereotype.Component;

@Component
public class OutboxMapper {

    public OutboxResponse toResponse(ProducerOutboxEntry entry) {
        return new OutboxResponse(
                entry.getId(),
                entry.getRecordId(),
                entry.getEventId(),
                entry.getStatus(),
                entry.getAttempts(),
                entry.getNextAttemptAt(),
                entry.getLastError(),
                entry.getSentAt(),
                entry.getCreatedAt()
        );
    }
}
