package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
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
public class UnprocessedEventSweeper {

    private static final Logger log = LoggerFactory.getLogger(UnprocessedEventSweeper.class);

    private final AmqpAdmin amqpAdmin;
    private final JdbcTemplate jdbcTemplate;
    private final MessagingProperties properties;
    private final EventRippleMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public UnprocessedEventSweeper(
            AmqpAdmin amqpAdmin,
            JdbcTemplate jdbcTemplate,
            MessagingProperties properties,
            EventRippleMetrics metrics,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.amqpAdmin = amqpAdmin;
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(fixedDelayString = "${eventripple.messaging.sweeper-interval-ms:60000}")
    public void scheduledSweep() {
        if (!properties.isRelayEnabled()) {
            return;
        }
        try {
            sweepOnce();
        } catch (Exception ex) {
            log.warn("Sweeper tick failed: {}", ex.getClass().getSimpleName());
        }
    }

    public int sweepOnce() {
        QueueInformation workInfo = amqpAdmin.getQueueInfo(RabbitConfig.EVENTS_WORK_QUEUE);
        if (workInfo != null && workInfo.getMessageCount() > 0) {
            log.debug("Skipping sweep: work queue has {} waiting messages", workInfo.getMessageCount());
            return 0;
        }

        Integer requeued = txTemplate.execute(status -> {
            Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
            LocalDateTime nowUtc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
            LocalDateTime cutoffUtc = LocalDateTime.ofInstant(
                    now.minus(Duration.ofMinutes(properties.getSweeperAgeMinutes())),
                    ZoneOffset.UTC
            );

            List<Long> stuckIds = jdbcTemplate.queryForList(
                    """
                    SELECT e.id
                    FROM activity_event e
                    WHERE e.status = 'RECEIVED'
                      AND e.received_at <= ?
                      AND NOT EXISTS (
                          SELECT 1 FROM outbox o
                          WHERE o.event_id = e.id
                            AND (o.published_at IS NULL OR o.created_at > ?)
                      )
                    ORDER BY e.received_at ASC, e.id ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                    """,
                    Long.class,
                    cutoffUtc,
                    cutoffUtc,
                    properties.getSweeperBatchSize()
            );

            for (Long eventId : stuckIds) {
                jdbcTemplate.update(
                        "INSERT INTO outbox (event_id, created_at) VALUES (?, ?)",
                        eventId,
                        nowUtc
                );
            }
            return stuckIds.size();
        });

        int count = requeued == null ? 0 : requeued;
        if (count > 0) {
            metrics.recordSweeperRequeued(count);
            log.info("Sweeper re-queued {} stuck RECEIVED events", count);
        }
        return count;
    }
}
