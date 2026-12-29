package com.eventripple.activityfeed.failedevent.service;

import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.OutboxEntry;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import com.eventripple.activityfeed.failedevent.dto.FailedEventResponse;
import com.eventripple.activityfeed.failedevent.dto.ReplayFailedEventResponse;
import com.eventripple.activityfeed.failedevent.entity.FailedEvent;
import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import com.eventripple.activityfeed.failedevent.mapper.FailedEventMapper;
import com.eventripple.activityfeed.failedevent.repository.FailedEventRepository;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class FailedEventService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_REASON_LENGTH = 1000;
    // Cap at 16,000 chars so even 4-byte UTF-8 emoji stay under MySQL TEXT's 65,535-byte limit.
    private static final int MAX_PAYLOAD_CHARS = 16_000;

    private final FailedEventRepository failedEventRepository;
    private final ActivityEventRepository activityEventRepository;
    private final OutboxRepository outboxRepository;
    private final FailedEventMapper mapper;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public FailedEventService(
            FailedEventRepository failedEventRepository,
            ActivityEventRepository activityEventRepository,
            OutboxRepository outboxRepository,
            FailedEventMapper mapper,
            JdbcTemplate jdbcTemplate,
            Clock clock
    ) {
        this.failedEventRepository = failedEventRepository;
        this.activityEventRepository = activityEventRepository;
        this.outboxRepository = outboxRepository;
        this.mapper = mapper;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /**
     * Inserts or resets the single {@code failed_event} row for {@code event}.
     * If a replayed event fails again, its existing row returns to {@code FAILED}.
     */
    @Transactional
    public void recordForEvent(ActivityEvent event, String reason) {
        LocalDateTime nowUtc = LocalDateTime.ofInstant(nowUtcMillis(), ZoneOffset.UTC);
        String safeReason = TemplateRenderer.truncate(
                (reason == null || reason.isBlank()) ? "Processing failed" : reason,
                MAX_REASON_LENGTH
        );
        jdbcTemplate.update(
                """
                INSERT INTO failed_event (event_id, source, external_id, payload, reason, status, failed_at, replayed_at)
                VALUES (?, ?, ?, NULL, ?, 'FAILED', ?, NULL)
                ON DUPLICATE KEY UPDATE
                    source = VALUES(source),
                    external_id = VALUES(external_id),
                    reason = VALUES(reason),
                    status = 'FAILED',
                    failed_at = VALUES(failed_at),
                    replayed_at = NULL
                """,
                event.getId(),
                event.getSource(),
                event.getExternalId(),
                safeReason,
                nowUtc
        );
    }

    /**
     * Stores a malformed/unparseable DLQ message with {@code event_id = NULL}.
     */
    @Transactional
    public void recordBrokenMessage(String rawPayload, String reason) {
        Instant now = nowUtcMillis();
        String safePayload = TemplateRenderer.truncate(rawPayload == null ? "" : rawPayload, MAX_PAYLOAD_CHARS);
        String safeReason = TemplateRenderer.truncate(
                (reason == null || reason.isBlank()) ? "Malformed DLQ message" : reason,
                MAX_REASON_LENGTH
        );
        failedEventRepository.saveAndFlush(new FailedEvent(
                null,
                null,
                null,
                safePayload,
                safeReason,
                now
        ));
    }

    @Transactional(readOnly = true)
    public PageResponse<FailedEventResponse> list(FailedEventStatus status, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pageable = PageRequest.of(page, size);
        Page<FailedEvent> result = (status == null)
                ? failedEventRepository.findAllByOrderByFailedAtDescIdDesc(pageable)
                : failedEventRepository.findByStatusOrderByFailedAtDescIdDesc(status, pageable);
        List<FailedEvent> rows = result.getContent();
        Map<Long, Integer> attemptsByEventId = loadAttemptsByEventId(rows);
        return new PageResponse<>(
                rows.stream()
                        .map(row -> mapper.toResponse(
                                row,
                                row.getEventId() == null ? null : attemptsByEventId.get(row.getEventId())
                        ))
                        .toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    private Map<Long, Integer> loadAttemptsByEventId(List<FailedEvent> rows) {
        List<Long> eventIds = rows.stream()
                .map(FailedEvent::getEventId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
        Map<Long, Integer> attemptsById = new HashMap<>();
        namedJdbc.query(
                "SELECT id, attempts FROM activity_event WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", eventIds),
                rs -> {
                    attemptsById.put(rs.getLong("id"), rs.getInt("attempts"));
                }
        );
        return attemptsById;
    }

    /**
     * Resets a failed event back to {@code RECEIVED} with {@code attempts = 0} and inserts a new
     * outbox row in one transaction. Pessimistic locking guarantees double clicks enqueue once.
     */
    @Transactional
    public ReplayFailedEventResponse replay(long failedEventId) {
        FailedEvent failedEvent = failedEventRepository.findByIdForUpdate(failedEventId)
                .orElseThrow(() -> new ResourceNotFoundException("Failed event not found: " + failedEventId));
        if (failedEvent.getEventId() == null) {
            throw new ConflictException("Cannot replay a broken message with no linked event");
        }
        if (failedEvent.getStatus() == FailedEventStatus.REPLAYED) {
            throw new ConflictException("Failed event has already been replayed");
        }

        ActivityEvent event = activityEventRepository.findByIdForUpdate(failedEvent.getEventId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Activity event not found: " + failedEvent.getEventId()
                ));

        Instant now = nowUtcMillis();
        event.resetForReplay();
        outboxRepository.saveAndFlush(new OutboxEntry(event.getId(), now));
        failedEvent.markReplayed(now);
        return mapper.toReplayResponse(failedEvent);
    }

    private Instant nowUtcMillis() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
