package com.eventripple.producer.record;

import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.outbox.ProducerOutboxEntry;
import com.eventripple.producer.outbox.ProducerOutboxRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RecordService {

    private final BusinessRecordRepository recordRepository;
    private final ProducerOutboxRepository outboxRepository;
    private final ProducerProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RecordService(
            BusinessRecordRepository recordRepository,
            ProducerOutboxRepository outboxRepository,
            ProducerProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.recordRepository = recordRepository;
        this.outboxRepository = outboxRepository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public RecordCreatedResponse create(CreateRecordRequest request) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Instant occurredAt = (request.occurredAt() == null || request.occurredAt().isBlank())
                ? now
                : OffsetDateTime.parse(request.occurredAt()).toInstant().truncatedTo(ChronoUnit.MILLIS);

        String source = properties.getSource();
        String eventId = source + "-" + UUID.randomUUID();
        String dataJson = request.data() == null ? null : objectMapper.writeValueAsString(request.data());

        try (var ignored = MDC.putCloseable("eventId", eventId)) {
            BusinessRecord record = recordRepository.saveAndFlush(new BusinessRecord(
                    source,
                    request.type(),
                    request.actor(),
                    request.actorId(),
                    request.subject(),
                    dataJson,
                    occurredAt,
                    now
            ));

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

            String payloadJson = objectMapper.writeValueAsString(eventPayload);
            ProducerOutboxEntry outbox = outboxRepository.saveAndFlush(
                    new ProducerOutboxEntry(record.getId(), eventId, payloadJson, now)
            );
            return new RecordCreatedResponse(record.getId(), outbox.getEventId(), source, outbox.getStatus());
        }
    }

    @Transactional(readOnly = true)
    public List<RecordResponse> listRecent() {
        return recordRepository.findTop50ByOrderByIdDesc().stream()
                .map(r -> new RecordResponse(
                        r.getId(),
                        r.getSource(),
                        r.getType(),
                        r.getActor(),
                        r.getActorId(),
                        r.getSubject(),
                        r.getData(),
                        r.getOccurredAt(),
                        r.getCreatedAt()
                ))
                .toList();
    }
}