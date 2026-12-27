package com.eventripple.activityfeed.observability;

import com.eventripple.activityfeed.config.RabbitConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EventRippleMetricsTest {

    @Test
    void reportsQueueDepthDbMetricsAndCountersWithSafeFallbacks() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AmqpAdmin amqpAdmin = mock(AmqpAdmin.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        EventRippleMetrics metrics = new EventRippleMetrics(registry, amqpAdmin, jdbc);

        when(amqpAdmin.getQueueInfo(RabbitConfig.EVENTS_WORK_QUEUE))
                .thenReturn(new QueueInformation(RabbitConfig.EVENTS_WORK_QUEUE, 7, 1));
        when(amqpAdmin.getQueueInfo(RabbitConfig.DLQ_QUEUE)).thenReturn(null);
        when(amqpAdmin.getQueueInfo(RabbitConfig.DLQ_PARKING_QUEUE)).thenThrow(new RuntimeException("down"));
        assertThat(metrics.queueDepth(RabbitConfig.EVENTS_WORK_QUEUE)).isEqualTo(7L);
        assertThat(metrics.queueDepth(RabbitConfig.DLQ_QUEUE)).isEqualTo(-1L);
        assertThat(metrics.queueDepth(RabbitConfig.DLQ_PARKING_QUEUE)).isEqualTo(-1L);

        when(jdbc.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(12L)
                .thenReturn(null)
                .thenThrow(new RuntimeException("db down"))
                .thenReturn(-5L)
                .thenReturn(null)
                .thenThrow(new RuntimeException("db down"))
                .thenReturn(9L)
                .thenReturn(null)
                .thenThrow(new RuntimeException("db down"));

        assertThat(metrics.outboxBacklog()).isEqualTo(12L);
        assertThat(metrics.outboxBacklog()).isEqualTo(0L);
        assertThat(metrics.outboxBacklog()).isEqualTo(-1L);

        assertThat(metrics.outboxOldestPendingAgeSeconds()).isEqualTo(0L);
        assertThat(metrics.outboxOldestPendingAgeSeconds()).isEqualTo(0L);
        assertThat(metrics.outboxOldestPendingAgeSeconds()).isEqualTo(-1L);

        assertThat(metrics.notificationOldestPendingAgeSeconds()).isEqualTo(9L);
        assertThat(metrics.notificationOldestPendingAgeSeconds()).isEqualTo(0L);
        assertThat(metrics.notificationOldestPendingAgeSeconds()).isEqualTo(-1L);

        metrics.recordProcessingFailure();
        metrics.recordDlqMessage();
        metrics.recordNotificationFailure();
        metrics.recordSweeperRequeued(0);
        metrics.recordSweeperRequeued(3);

        assertThat(registry.counter("eventripple.processing.failures").count()).isEqualTo(1.0);
        assertThat(registry.counter("eventripple.dlq.dead_lettered").count()).isEqualTo(1.0);
        assertThat(registry.counter("eventripple.notifications.failures").count()).isEqualTo(1.0);
        assertThat(registry.counter("eventripple.sweeper.requeued").count()).isEqualTo(3.0);

        assertThat(registry.get("eventripple.outbox.backlog").gauge().value()).isNotNaN();
        assertThat(registry.get("eventripple.dlq.count").gauge().value()).isNotNaN();
        assertThat(registry.get("eventripple.outbox.oldest.age.seconds").gauge().value()).isNotNaN();
        assertThat(registry.get("eventripple.notifications.oldest.age.seconds").gauge().value()).isNotNaN();
    }
}
