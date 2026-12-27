package com.eventripple.producer.record.mapper;

import com.eventripple.producer.record.dto.CreateRecordRequest;
import com.eventripple.producer.record.dto.RecordResponse;
import com.eventripple.producer.record.entity.BusinessRecord;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class RecordMapper {

    public BusinessRecord toEntity(
            String source,
            CreateRecordRequest request,
            String dataJson,
            Instant occurredAt,
            Instant createdAt
    ) {
        return new BusinessRecord(
                source,
                request.type(),
                request.actor(),
                request.actorId(),
                request.subject(),
                dataJson,
                occurredAt,
                createdAt
        );
    }

    public Map<String, Object> toEventPayload(
            String eventId,
            String source,
            CreateRecordRequest request,
            Instant occurredAt
    ) {
        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("id", eventId);
        eventPayload.put("source", source);
        eventPayload.put("type", request.type());
        eventPayload.put("occurredAt", occurredAt.toString());
        if (request.actor() != null) {
            eventPayload.put("actor", request.actor());
        }
        if (request.actorId() != null) {
            eventPayload.put("actorId", request.actorId());
        }
        eventPayload.put("subject", request.subject());
        if (request.data() != null) {
            eventPayload.put("data", request.data());
        }
        return eventPayload;
    }

    public RecordResponse toResponse(BusinessRecord record) {
        return new RecordResponse(
                record.getId(),
                record.getSource(),
                record.getType(),
                record.getActor(),
                record.getActorId(),
                record.getSubject(),
                record.getData(),
                record.getOccurredAt(),
                record.getCreatedAt()
        );
    }
}
