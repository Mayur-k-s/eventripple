package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.config.SlackProperties;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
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

@Component
public class NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(NotificationSender.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final JdbcTemplate jdbcTemplate;
    private final FeedNotifier feedNotifier;
    private final SlackProperties properties;
    private final Clock clock;
    private final TransactionTemplate txTemplate;
    private final EventRippleMetrics metrics;

    public NotificationSender(
            JdbcTemplate jdbcTemplate,
            FeedNotifier feedNotifier,
            SlackProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager,
            EventRippleMetrics metrics
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.feedNotifier = feedNotifier;
        this.properties = properties;
        this.clock = clock;
        this.metrics = metrics;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(fixedDelayString = "${eventripple.notify.poll-interval-ms:1000}")
    public void scheduledSend() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            sendNextDue();
        } catch (Exception ex) {
            log.warn("Notification sender tick failed", ex);
        }
    }

    public boolean sendNextDue() {
        ClaimedDelivery claimed = claimNextDue();
        if (claimed == null) {
            return false;
        }

        // Network call happens strictly outside any database transaction.
        try (var _ = MDC.putCloseable("eventId", Long.toString(claimed.eventId()))) {
            try {
                feedNotifier.send(claimed.message());
                markSent(claimed.id(), claimed.attempts() + 1);
            } catch (Exception ex) {
                metrics.recordNotificationFailure();
                Long retryAfterSeconds = ex instanceof NotificationSendException nse
                        ? nse.getRetryAfterSeconds()
                        : null;
                markFailure(claimed.id(), claimed.attempts() + 1, sanitizeError(ex), retryAfterSeconds);
            }
        }
        return true;
    }

    ClaimedDelivery claimNextDue() {
        return txTemplate.execute(status -> {
            Instant now = nowUtcMillis();
            LocalDateTime nowUtc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
            List<ClaimedDelivery> rows = jdbcTemplate.query(
                    """
                    SELECT id, event_id, message, attempts
                    FROM notification_delivery
                    WHERE status = 'PENDING' AND next_attempt_at <= ?
                    ORDER BY next_attempt_at ASC, id ASC
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED
                    """,
                    (rs, rowNum) -> new ClaimedDelivery(
                            rs.getLong("id"),
                            rs.getLong("event_id"),
                            rs.getString("message"),
                            rs.getInt("attempts")
                    ),
                    nowUtc
            );
            if (rows.isEmpty()) {
                return null;
            }
            ClaimedDelivery claimed = rows.get(0);
            LocalDateTime leaseUntil = LocalDateTime.ofInstant(
                    now.plusSeconds(properties.getLeaseSeconds()),
                    ZoneOffset.UTC
            );
            jdbcTemplate.update(
                    "UPDATE notification_delivery SET next_attempt_at = ? WHERE id = ?",
                    leaseUntil,
                    claimed.id()
            );
            return claimed;
        });
    }

    private void markSent(long id, int attempts) {
        txTemplate.executeWithoutResult(status -> {
            LocalDateTime nowUtc = LocalDateTime.ofInstant(nowUtcMillis(), ZoneOffset.UTC);
            jdbcTemplate.update(
                    """
                    UPDATE notification_delivery
                    SET status = 'SENT', attempts = ?, sent_at = ?, last_error = NULL
                    WHERE id = ? AND status = 'PENDING'
                    """,
                    attempts,
                    nowUtc,
                    id
            );
            log.info("Notification delivery id={} marked SENT after {} attempt(s)", id, attempts);
        });
    }

    private void markFailure(long id, int attempts, String error, Long retryAfterSeconds) {
        txTemplate.executeWithoutResult(status -> {
            Instant now = nowUtcMillis();
            if (attempts >= properties.getMaxAttempts()) {
                jdbcTemplate.update(
                        """
                        UPDATE notification_delivery
                        SET status = 'FAILED', attempts = ?, last_error = ?
                        WHERE id = ?
                        """,
                        attempts,
                        error,
                        id
                );
                log.warn("Notification delivery id={} marked FAILED after {} attempts", id, attempts);
            } else {
                long delaySeconds = computeDelaySeconds(attempts, retryAfterSeconds);
                LocalDateTime nextAttempt = LocalDateTime.ofInstant(
                        now.plus(Duration.ofSeconds(delaySeconds)),
                        ZoneOffset.UTC
                );
                jdbcTemplate.update(
                        """
                        UPDATE notification_delivery
                        SET status = 'PENDING', attempts = ?, next_attempt_at = ?, last_error = ?
                        WHERE id = ?
                        """,
                        attempts,
                        nextAttempt,
                        error,
                        id
                );
                log.warn("Notification delivery id={} failed attempt {}; retrying in {}s", id, attempts, delaySeconds);
            }
        });
    }

    long computeDelaySeconds(int attempt, Long retryAfterSeconds) {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return retryAfterSeconds;
        }
        long multiplier = 1L << Math.min(Math.max(attempt - 1, 0), 6);
        return properties.getBaseBackoffSeconds() * multiplier;
    }

    private String sanitizeError(Throwable ex) {
        String msg = ex.getMessage();
        String text = (msg == null || msg.isBlank())
                ? ex.getClass().getSimpleName()
                : msg;
        return TemplateRenderer.truncate(text, MAX_ERROR_LENGTH);
    }

    private Instant nowUtcMillis() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    record ClaimedDelivery(long id, long eventId, String message, int attempts) {
    }
}
