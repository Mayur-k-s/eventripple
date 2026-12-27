package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbcTemplate;
    private final ConfirmedRabbitPublisher publisher;
    private final MessagingProperties properties;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public OutboxRelay(
            JdbcTemplate jdbcTemplate,
            ConfirmedRabbitPublisher publisher,
            MessagingProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.publisher = publisher;
        this.properties = properties;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(fixedDelayString = "${eventripple.messaging.relay-interval-ms:1000}")
    public void scheduledRelay() {
        if (!properties.isRelayEnabled()) {
            return;
        }
        try {
            relayOnce();
        } catch (Exception ex) {
            log.warn("Outbox relay tick failed: {}", ex.getClass().getSimpleName());
        }
    }

    public int relayOnce() {
        Integer published = txTemplate.execute(status -> {
            List<OutboxRow> rows = claimUnpublishedRows();
            if (rows.isEmpty()) {
                return 0;
            }
            List<PendingConfirm> pending = publishBatch(rows);
            if (pending.isEmpty()) {
                return 0;
            }
            List<Long> confirmedIds = awaitConfirmedIds(pending);
            if (confirmedIds.isEmpty()) {
                return 0;
            }
            markPublished(confirmedIds);
            return confirmedIds.size();
        });
        return published == null ? 0 : published;
    }

    private List<OutboxRow> claimUnpublishedRows() {
        return jdbcTemplate.query(
                """
                SELECT id, event_id
                FROM outbox
                WHERE published_at IS NULL
                ORDER BY id ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """,
                (rs, rowNum) -> new OutboxRow(rs.getLong("id"), rs.getLong("event_id")),
                properties.getRelayBatchSize()
        );
    }

    private List<PendingConfirm> publishBatch(List<OutboxRow> rows) {
        List<PendingConfirm> pending = new ArrayList<>(rows.size());
        for (OutboxRow row : rows) {
            try (var ignored = MDC.putCloseable("eventId", Long.toString(row.eventId()))) {
                CorrelationData correlation = publisher.sendAsync(
                        RabbitConfig.EVENTS_EXCHANGE,
                        RabbitConfig.EVENTS_ROUTING_KEY,
                        row.eventId()
                );
                pending.add(new PendingConfirm(row.id(), correlation));
            } catch (Exception ex) {
                log.warn("Failed to publish outbox row id={} eventId={}: {}",
                        row.id(), row.eventId(), ex.getClass().getSimpleName());
            }
        }
        return pending;
    }

    private List<Long> awaitConfirmedIds(List<PendingConfirm> pending) {
        long deadlineNanos = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(properties.getConfirmTimeoutMs());
        List<Long> confirmedIds = new ArrayList<>(pending.size());
        for (PendingConfirm item : pending) {
            if (publisher.awaitConfirm(item.correlationData(), deadlineNanos)) {
                confirmedIds.add(item.outboxId());
            }
        }
        return confirmedIds;
    }

    private void markPublished(List<Long> confirmedIds) {
        LocalDateTime publishedAtUtc = LocalDateTime.ofInstant(
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS),
                ZoneOffset.UTC
        );
        String placeholders = String.join(",", confirmedIds.stream().map(id -> "?").toList());
        Object[] params = new Object[confirmedIds.size() + 1];
        params[0] = publishedAtUtc;
        for (int i = 0; i < confirmedIds.size(); i++) {
            params[i + 1] = confirmedIds.get(i);
        }
        jdbcTemplate.update(
                "UPDATE outbox SET published_at = ? WHERE id IN (" + placeholders + ")",
                params
        );
    }

    private record OutboxRow(long id, long eventId) {
    }

    private record PendingConfirm(long outboxId, CorrelationData correlationData) {
    }
}
