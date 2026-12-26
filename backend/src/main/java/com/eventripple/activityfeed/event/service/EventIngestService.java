package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.OutboxEntry;
import com.eventripple.activityfeed.event.mapper.EventMapper;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class EventIngestService {

    private static final Logger log = LoggerFactory.getLogger(EventIngestService.class);
    private static final Duration MAX_FUTURE_SKEW = Duration.ofMinutes(5);
    private static final int MYSQL_DUPLICATE_KEY_ERROR = 1062;
    private static final int MYSQL_DEADLOCK_ERROR = 1213;
    private static final int MAX_DEADLOCK_ATTEMPTS = 3;
    private static final long DEADLOCK_BACKOFF_BASE_MS = 10L;
    private static final long DEADLOCK_BACKOFF_JITTER_MS = 15L;
    private static final String SOURCE_EXTERNAL_ID_KEY = "uq_activity_event_source_external_id";

    private final ActivityEventRepository activityEventRepository;
    private final OutboxRepository outboxRepository;
    private final EventMapper eventMapper;
    private final EventIdHasher eventIdHasher;
    private final Clock clock;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    public EventIngestService(
            ActivityEventRepository activityEventRepository,
            OutboxRepository outboxRepository,
            EventMapper eventMapper,
            EventIdHasher eventIdHasher,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.activityEventRepository = activityEventRepository;
        this.outboxRepository = outboxRepository;
        this.eventMapper = eventMapper;
        this.eventIdHasher = eventIdHasher;
        this.clock = clock;

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTx.setReadOnly(true);
    }

    public EventAcceptedResponse ingest(EventRequest request) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Instant occurredAt = OffsetDateTime.parse(request.occurredAt())
                .toInstant()
                .truncatedTo(ChronoUnit.MILLIS);

        if (occurredAt.isAfter(now.plus(MAX_FUTURE_SKEW))) {
            throw new IllegalArgumentException("occurredAt must not be more than 5 minutes in the future");
        }

        JsonNode normalizedData = eventIdHasher.normalizeData(request.data());
        String canonicalDataJson = eventIdHasher.toCanonicalJson(normalizedData);
        String externalId = request.id() != null
                ? request.id()
                : eventIdHasher.hash(
                        request.source(),
                        request.type(),
                        request.actor(),
                        request.actorId(),
                        request.subject(),
                        occurredAt,
                        normalizedData
                );

        try (var ignored = MDC.putCloseable("eventId", externalId)) {
            for (int attempt = 1; attempt <= MAX_DEADLOCK_ATTEMPTS; attempt++) {
                try {
                    ActivityEvent saved = writeTx.execute(status -> {
                        ActivityEvent event = eventMapper.toEntity(
                                request,
                                externalId,
                                occurredAt,
                                canonicalDataJson,
                                now
                        );
                        ActivityEvent persisted = activityEventRepository.saveAndFlush(event);
                        outboxRepository.saveAndFlush(new OutboxEntry(persisted.getId(), now));
                        return persisted;
                    });
                    return eventMapper.toAcceptedResponse(saved);
                } catch (DataIntegrityViolationException ex) {
                    if (!isDuplicateSourceExternalId(ex)) {
                        throw ex;
                    }
                    return handleDuplicate(request, externalId, occurredAt, normalizedData);
                } catch (DataAccessException ex) {
                    if (!isDeadlock(ex) || attempt == MAX_DEADLOCK_ATTEMPTS) {
                        throw ex;
                    }
                    log.warn(
                            "MySQL deadlock during event ingest (attempt {}/{}), retrying: source={}, externalId={}",
                            attempt,
                            MAX_DEADLOCK_ATTEMPTS,
                            request.source(),
                            externalId
                    );
                    sleepBeforeRetry(attempt);
                }
            }
            throw new IllegalStateException("Unreachable: deadlock retry loop exited without returning or throwing");
        }
    }

    private EventAcceptedResponse handleDuplicate(
            EventRequest request,
            String externalId,
            Instant occurredAt,
            JsonNode normalizedData
    ) {
        ActivityEvent existing = readTx.execute(status ->
                activityEventRepository.findBySourceAndExternalId(request.source(), externalId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Duplicate detected but existing event not found for source=" + request.source()
                        ))
        );

        JsonNode existingData = eventIdHasher.parseJson(existing.getData());
        boolean samePayload = Objects.equals(existing.getType(), request.type())
                && Objects.equals(existing.getActor(), request.actor())
                && Objects.equals(existing.getActorId(), request.actorId())
                && Objects.equals(existing.getSubject(), request.subject())
                && Objects.equals(existing.getOccurredAt(), occurredAt)
                && eventIdHasher.jsonEquals(existingData, normalizedData);

        if (!samePayload) {
            log.warn(
                    "Duplicate event received with different payload: source={}, externalId={}, existingEventId={}",
                    request.source(),
                    externalId,
                    existing.getId()
            );
        }

        return eventMapper.toAcceptedResponse(existing);
    }

    private boolean isDuplicateSourceExternalId(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx
                    && sqlEx.getErrorCode() == MYSQL_DUPLICATE_KEY_ERROR
                    && sqlEx.getMessage() != null
                    && sqlEx.getMessage().toLowerCase().contains(SOURCE_EXTERNAL_ID_KEY)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isDeadlock(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx && sqlEx.getErrorCode() == MYSQL_DEADLOCK_ERROR) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private void sleepBeforeRetry(int attempt) {
        long delayMs = DEADLOCK_BACKOFF_BASE_MS * attempt
                + ThreadLocalRandom.current().nextLong(DEADLOCK_BACKOFF_JITTER_MS);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying after deadlock", ex);
        }
    }
}
