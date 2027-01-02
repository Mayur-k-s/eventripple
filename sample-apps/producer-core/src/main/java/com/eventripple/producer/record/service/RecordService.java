package com.eventripple.producer.record.service;

import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.outbox.entity.ProducerOutboxEntry;
import com.eventripple.producer.outbox.repository.ProducerOutboxRepository;
import com.eventripple.producer.record.dto.CreateRecordRequest;
import com.eventripple.producer.record.dto.RecordCreatedResponse;
import com.eventripple.producer.record.dto.RecordResponse;
import com.eventripple.producer.record.entity.BusinessRecord;
import com.eventripple.producer.record.mapper.RecordMapper;
import com.eventripple.producer.record.repository.BusinessRecordRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RecordService {

    private final BusinessRecordRepository recordRepository;
    private final ProducerOutboxRepository outboxRepository;
    private final RecordMapper recordMapper;
    private final ProducerProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RecordService(
            BusinessRecordRepository recordRepository,
            ProducerOutboxRepository outboxRepository,
            RecordMapper recordMapper,
            ProducerProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.recordRepository = recordRepository;
        this.outboxRepository = outboxRepository;
        this.recordMapper = recordMapper;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public RecordCreatedResponse create(CreateRecordRequest request) {
        String source = properties.getSource();
        return createWithEventId(request, source + "-" + UUID.randomUUID());
    }

    @Transactional
    public RecordCreatedResponse createWithEventId(CreateRecordRequest request, String eventId) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Instant occurredAt = (request.occurredAt() == null || request.occurredAt().isBlank())
                ? now
                : OffsetDateTime.parse(request.occurredAt()).toInstant().truncatedTo(ChronoUnit.MILLIS);

        String source = properties.getSource();
        String dataJson = request.data() == null ? null : objectMapper.writeValueAsString(request.data());

        try (var _ = MDC.putCloseable("eventId", eventId)) {
            BusinessRecord record = recordRepository.saveAndFlush(
                    recordMapper.toEntity(source, request, dataJson, occurredAt, now)
            );
            Map<String, Object> eventPayload = recordMapper.toEventPayload(eventId, source, request, occurredAt);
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
                .map(recordMapper::toResponse)
                .toList();
    }
}