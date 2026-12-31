package com.eventripple.producer.outbox.service;

import com.eventripple.producer.client.AggregatorClient;
import com.eventripple.producer.client.AggregatorClient.PermanentFailure;
import com.eventripple.producer.client.AggregatorClient.Retryable;
import com.eventripple.producer.client.AggregatorClient.SendOutcome;
import com.eventripple.producer.client.AggregatorClient.Sent;
import com.eventripple.producer.config.ProducerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Claims pending producer outbox rows safely across multiple instances using
 * {@code FOR UPDATE SKIP LOCKED} in {@code READ COMMITTED} isolation, commits
 * the lease before making any HTTP call, and records outcomes in a new transaction.
 *
 * <p>Only HTTP 400, 403, and 413 transition a row to {@code FAILED}. All other failures
 * (401, 429, 5xx, network errors, unexpected statuses) keep retrying indefinitely at
 * capped exponential backoff with no maximum attempts.
 */
@Component
public class ProducerOutboxSender {

    private static final Logger log = LoggerFactory.getLogger(ProducerOutboxSender.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final JdbcTemplate jdbcTemplate;
    private final AggregatorClient aggregatorClient;
    private final ProducerProperties properties;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public ProducerOutboxSender(
            JdbcTemplate jdbcTemplate,
            AggregatorClient aggregatorClient,
            ProducerProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.aggregatorClient = aggregatorClient;
        this.properties = properties;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(fixedDelayString = "${producer.poll-interval-ms:1000}")
    public void scheduledSend() {
        if (!properties.isSenderEnabled()) {
            return;
        }
        try {
            sendDueBatch();
        } catch (Exception ex) {
            log.warn("Producer outbox sender tick failed", ex);
        }
    }

    public int sendDueBatch() {
        List<ClaimedOutbox> batch = claimDueBatch();
        if (batch.isEmpty()) {
            return 0;
        }

        // Network calls happen strictly outside any database transaction.
        int sentCount = 0;
        for (ClaimedOutbox row : batch) {
            if (dispatchRow(row)) {
                sentCount++;
            }
        }
        return sentCount;
    }

    private boolean dispatchRow(ClaimedOutbox row) {
        try (var _ = MDC.putCloseable("eventId", row.eventId())) {
            SendOutcome outcome = aggregatorClient.postEvent(row.payload());
            return recordOutcome(row, outcome);
        }
    }

    private boolean recordOutcome(ClaimedOutbox row, SendOutcome outcome) {
        int newAttempts = row.attempts() + 1;
        return switch (outcome) {
            case Sent _ -> {
                markSent(row.id(), newAttempts);
                yield true;
            }
            case PermanentFailure pf -> {
                markFailed(row.id(), newAttempts, truncate(pf.reason()));
                log.warn("Producer outbox row id={} marked FAILED permanently: {}", row.id(), pf.reason());
                yield false;
            }
            case Retryable r -> {
                handleRetryable(row.id(), newAttempts, r);
                yield false;
            }
        };
    }

    private void handleRetryable(long rowId, int newAttempts, Retryable retryable) {
        long delaySeconds = computeDelaySeconds(newAttempts, retryable.retryAfterSeconds());
        markRetry(rowId, newAttempts, delaySeconds, truncate(retryable.reason()));
        if (retryable.status() == 401 && newAttempts >= 2) {
            log.warn("Repeated HTTP 401 from aggregator (attempt {}, retrying in {}s) — service token may be expired or invalid. Renew SERVICE_TOKEN and restart producer.",
                    newAttempts, delaySeconds);
        } else if (retryable.status() == 401) {
            log.warn("HTTP 401 from aggregator (attempt 1, retrying in {}s) — check SERVICE_TOKEN validity.",
                    delaySeconds);
        } else {
            log.debug("Producer outbox row id={} attempt {} retryable ({}); next retry in {}s",
                    rowId, newAttempts, retryable.reason(), delaySeconds);
        }
    }

    List<ClaimedOutbox> claimDueBatch() {
        return txTemplate.execute(status -> {
            Instant now = nowUtcMillis();
            LocalDateTime nowUtc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
            List<ClaimedOutbox> rows = jdbcTemplate.query(
                    """
                    SELECT id, event_id, payload, attempts
                    FROM producer_outbox
                    WHERE status = 'PENDING' AND next_attempt_at <= ?
                    ORDER BY next_attempt_at ASC, id ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                    """,
                    (rs, rowNum) -> new ClaimedOutbox(
                            rs.getLong("id"),
                            rs.getString("event_id"),
                            rs.getString("payload"),
                            rs.getInt("attempts")
                    ),
                    nowUtc,
                    properties.getBatchSize()
            );
            if (rows.isEmpty()) {
                return List.of();
            }
            LocalDateTime leaseUntil = LocalDateTime.ofInstant(
                    now.plusSeconds(properties.getLeaseSeconds()),
                    ZoneOffset.UTC
            );
            for (ClaimedOutbox row : rows) {
                jdbcTemplate.update(
                        "UPDATE producer_outbox SET next_attempt_at = ? WHERE id = ?",
                        leaseUntil,
                        row.id()
                );
            }
            return rows;
        });
    }

    private void markSent(long id, int attempts) {
        txTemplate.executeWithoutResult(status -> {
            LocalDateTime nowUtc = LocalDateTime.ofInstant(nowUtcMillis(), ZoneOffset.UTC);
            jdbcTemplate.update(
                    """
                    UPDATE producer_outbox
                    SET status = 'SENT', attempts = ?, sent_at = ?, last_error = NULL
                    WHERE id = ?
                    """,
                    attempts,
                    nowUtc,
                    id
            );
            log.info("Producer outbox row id={} marked SENT after {} attempt(s)", id, attempts);
        });
    }

    private void markFailed(long id, int attempts, String error) {
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                """
                UPDATE producer_outbox
                SET status = 'FAILED', attempts = ?, last_error = ?
                WHERE id = ?
                """,
                attempts,
                error,
                id
        ));
    }

    private void markRetry(long id, int attempts, long delaySeconds, String error) {
        txTemplate.executeWithoutResult(status -> {
            LocalDateTime nextAttempt = LocalDateTime.ofInstant(
                    nowUtcMillis().plus(Duration.ofSeconds(delaySeconds)),
                    ZoneOffset.UTC
            );
            jdbcTemplate.update(
                    """
                    UPDATE producer_outbox
                    SET status = 'PENDING', attempts = ?, next_attempt_at = ?, last_error = ?
                    WHERE id = ?
                    """,
                    attempts,
                    nextAttempt,
                    error,
                    id
            );
        });
    }

    long computeDelaySeconds(int attempt, Long retryAfterSeconds) {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return retryAfterSeconds;
        }
        long shift = Math.min(Math.max(attempt - 1, 0), 10);
        long delay = properties.getBaseBackoffSeconds() * (1L << shift);
        return Math.min(delay, properties.getMaxBackoffSeconds());
    }

    private String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    private Instant nowUtcMillis() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    record ClaimedOutbox(long id, String eventId, String payload, int attempts) {
    }
}