package com.eventripple.activityfeed.observability;

import com.eventripple.activityfeed.config.RabbitConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class EventRippleMetrics {

    private static final Logger log = LoggerFactory.getLogger(EventRippleMetrics.class);

    private final AmqpAdmin amqpAdmin;
    private final JdbcTemplate jdbcTemplate;
    private final Counter processingFailures;
    private final Counter dlqDeadLettered;
    private final Counter notificationFailures;
    private final Counter sweeperRequeued;

    public EventRippleMetrics(MeterRegistry registry, AmqpAdmin amqpAdmin, JdbcTemplate jdbcTemplate) {
        this.amqpAdmin = amqpAdmin;
        this.jdbcTemplate = jdbcTemplate;

        List<String> queues = List.of(
                RabbitConfig.EVENTS_WORK_QUEUE,
                RabbitConfig.RETRY_QUEUE_1,
                RabbitConfig.RETRY_QUEUE_2,
                RabbitConfig.RETRY_QUEUE_3,
                RabbitConfig.DLQ_QUEUE,
                RabbitConfig.DLQ_PARKING_QUEUE,
                RabbitConfig.DLQ_RETRY_QUEUE
        );
        for (String queue : queues) {
            Gauge.builder("eventripple.queue.depth", this, m -> m.queueDepth(queue))
                    .tag("queue", queue)
                    .description("Current message count from AmqpAdmin")
                    .register(registry);
        }

        Gauge.builder("eventripple.dlq.count", this,
                        m -> m.queueDepth(RabbitConfig.DLQ_QUEUE) + m.queueDepth(RabbitConfig.DLQ_PARKING_QUEUE))
                .description("Messages in DLQ and DLQ parking queue")
                .register(registry);

        Gauge.builder("eventripple.outbox.backlog", this, m -> m.outboxBacklog())
                .description("Unpublished outbox row count")
                .register(registry);

        Gauge.builder("eventripple.outbox.oldest.age.seconds", this, m -> m.outboxOldestPendingAgeSeconds())
                .description("Age in seconds of the oldest unpublished outbox row")
                .register(registry);

        Gauge.builder("eventripple.notifications.oldest.age.seconds", this,
                        m -> m.notificationOldestPendingAgeSeconds())
                .description("Age in seconds of the oldest pending notification delivery")
                .register(registry);

        this.processingFailures = Counter.builder("eventripple.processing.failures")
                .description("Total event processing attempt failures")
                .register(registry);
        this.dlqDeadLettered = Counter.builder("eventripple.dlq.dead_lettered")
                .description("Total messages handled by the DLQ consumer")
                .register(registry);
        this.notificationFailures = Counter.builder("eventripple.notifications.failures")
                .description("Total Slack notification delivery failures")
                .register(registry);
        this.sweeperRequeued = Counter.builder("eventripple.sweeper.requeued")
                .description("Total stuck events re-queued by the sweeper")
                .register(registry);
    }

    public long queueDepth(String queueName) {
        try {
            QueueInformation info = amqpAdmin.getQueueInfo(queueName);
            return info == null ? -1L : info.getMessageCount();
        } catch (Exception ex) {
            log.warn("Could not read queue depth for queue={}", queueName, ex);
            return -1L;
        }
    }

    public long outboxBacklog() {
        try {
            Long value = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM outbox WHERE published_at IS NULL",
                    Long.class
            );
            return value == null ? 0L : value;
        } catch (Exception ex) {
            log.warn("Could not read outbox backlog metric", ex);
            return -1L;
        }
    }

    public long outboxOldestPendingAgeSeconds() {
        try {
            Long value = jdbcTemplate.queryForObject(
                    """
                    SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(created_at), UTC_TIMESTAMP(3)), 0)
                    FROM outbox
                    WHERE published_at IS NULL
                    """,
                    Long.class
            );
            return value == null ? 0L : Math.max(0L, value);
        } catch (Exception ex) {
            log.warn("Could not read outbox oldest pending age metric", ex);
            return -1L;
        }
    }

    public long notificationOldestPendingAgeSeconds() {
        try {
            Long value = jdbcTemplate.queryForObject(
                    """
                    SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(next_attempt_at), UTC_TIMESTAMP(3)), 0)
                    FROM notification_delivery
                    WHERE status = 'PENDING' AND next_attempt_at <= UTC_TIMESTAMP(3)
                    """,
                    Long.class
            );
            return value == null ? 0L : Math.max(0L, value);
        } catch (Exception ex) {
            log.warn("Could not read notification oldest pending age metric", ex);
            return -1L;
        }
    }

    public void recordProcessingFailure() {
        processingFailures.increment();
    }

    public void recordDlqMessage() {
        dlqDeadLettered.increment();
    }

    public void recordNotificationFailure() {
        notificationFailures.increment();
    }

    public void recordSweeperRequeued(int count) {
        if (count > 0) {
            sweeperRequeued.increment(count);
        }
    }
}
