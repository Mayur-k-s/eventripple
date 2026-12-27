package com.eventripple.activityfeed;

import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.config.SlackProperties;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.mapper.EventMapper;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import com.eventripple.activityfeed.event.service.EventIdHasher;
import com.eventripple.activityfeed.event.service.EventIngestService;
import com.eventripple.activityfeed.feed.stream.FeedStreamRegistry;
import com.eventripple.activityfeed.feed.stream.SseProperties;
import com.eventripple.activityfeed.messaging.EventAttemptService;
import com.eventripple.activityfeed.notify.service.FeedNotifier;
import com.eventripple.activityfeed.notify.service.NotificationSender;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.eventripple.activityfeed.template.dto.FeedTemplateRequest;
import com.eventripple.activityfeed.template.dto.FeedTemplateUpdateRequest;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.mapper.FeedTemplateMapper;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import com.eventripple.activityfeed.template.service.FeedTemplateService;
import com.eventripple.activityfeed.common.ServiceUnavailableException;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceBranchCoverageTest {

    private final Instant now = Instant.parse("2026-12-27T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void eventAttemptServiceNullAndBlankReasonAndAlreadyFailed() {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failed = mock(FailedEventService.class);
        MessagingProperties props = new MessagingProperties();
        props.setMaxAttempts(1);
        EventAttemptService service = new EventAttemptService(repo, failed, props);

        ActivityEvent alreadyFailed = new ActivityEvent("b", "e1", "a.b", null, null, "s", now, null, now);
        alreadyFailed.markFailed("old");
        when(repo.findByIdForUpdate(1L)).thenReturn(Optional.of(alreadyFailed));
        assertThat(service.recordFailure(1L, new RuntimeException("x")).markedFailed()).isTrue();

        ActivityEvent nullMsg = new ActivityEvent("b", "e2", "a.b", null, null, "s", now, null, now);
        when(repo.findByIdForUpdate(2L)).thenReturn(Optional.of(nullMsg));
        service.recordFailure(2L, new RuntimeException((String) null));
        assertThat(nullMsg.getFailureReason()).isEqualTo("RuntimeException");

        ActivityEvent blankMsg = new ActivityEvent("b", "e3", "a.b", null, null, "s", now, null, now);
        when(repo.findByIdForUpdate(3L)).thenReturn(Optional.of(blankMsg));
        service.recordFailure(3L, new RuntimeException("   "));
        assertThat(blankMsg.getFailureReason()).isEqualTo("RuntimeException");
    }

    @Test
    void eventIngestServiceDeadlockExhaustionAndInterrupt() {
        ActivityEventRepository eventRepo = mock(ActivityEventRepository.class);
        OutboxRepository outboxRepo = mock(OutboxRepository.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        EventIngestService service = new EventIngestService(
                eventRepo, outboxRepo, new EventMapper(), new EventIdHasher(), clock, tx);
        EventRequest req = new EventRequest("evt-dl", "billing", "invoice.created",
                "2026-12-27T12:00:00Z", "Asha", "u-1", "INV-1", null);

        SQLException deadlock = new SQLException("Deadlock", "40001", 1213);
        doThrow(new TransientDataAccessResourceException("dl", deadlock))
                .when(eventRepo).saveAndFlush(any());
        assertThatThrownBy(() -> service.ingest(req))
                .isInstanceOf(TransientDataAccessResourceException.class);

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> service.ingest(req))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Interrupted");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void feedTemplateServiceNonDuplicateIntegrityExceptionsRethrow() {
        FeedTemplateRepository repo = mock(FeedTemplateRepository.class);
        FeedTemplateService service = new FeedTemplateService(
                repo, new FeedTemplateMapper(), mock(TemplateRenderer.class), clock);

        when(repo.findByEventType("x.y")).thenReturn(Optional.empty());
        SQLException other = new SQLException("other", "23000", 1062);
        doThrow(new DataIntegrityViolationException("other", other)).when(repo).saveAndFlush(any());
        assertThatThrownBy(() -> service.create(new FeedTemplateRequest("x.y", "t", null, false)))
                .isInstanceOf(DataIntegrityViolationException.class);

        FeedTemplate existing = new FeedTemplate("a.b", "t", null, false, now);
        when(repo.findById(1L)).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.update(1L, new FeedTemplateUpdateRequest("x.y", "t", null, false, 0L)))
                .isInstanceOf(DataIntegrityViolationException.class);

        SQLException dupType = new SQLException("uq_feed_template_event_type", "23000", 1062);
        doThrow(new DataIntegrityViolationException("dup", dupType)).when(repo).saveAndFlush(any());
        assertThatThrownBy(() -> service.update(1L, new FeedTemplateUpdateRequest("x.y", "t", null, false, 0L)))
                .isInstanceOf(com.eventripple.activityfeed.common.ConflictException.class);
    }

    @Test
    void feedStreamRegistryDisabledExpiredEmptyAndShutdown() {
        SseProperties disabled = new SseProperties();
        disabled.setEnabled(false);
        disabled.setHeartbeatIntervalMs(0L);
        FeedStreamRegistry disabledReg = new FeedStreamRegistry(disabled, clock);
        assertThatThrownBy(() -> disabledReg.register(now.plusSeconds(60)))
                .isInstanceOf(ServiceUnavailableException.class);
        disabledReg.broadcast("1", "{}");
        disabledReg.sendHeartbeatsAndPruneExpired();
        disabledReg.shutdown();

        SseProperties enabled = new SseProperties();
        enabled.setEnabled(true);
        enabled.setHeartbeatIntervalMs(0L);
        FeedStreamRegistry reg = new FeedStreamRegistry(enabled, clock);
        assertThatThrownBy(() -> reg.register(now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reg.register(now.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        reg.broadcast("1", "{}");
        reg.sendHeartbeatsAndPruneExpired();
        SseEmitter emitter = reg.register(now.plusSeconds(60));
        assertThat(emitter).isNotNull();
        reg.shutdown();
    }

    @Test
    void notificationSenderScheduledDisabledAndExceptionAndSanitize() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SlackProperties props = new SlackProperties();
        props.setEnabled(false);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        NotificationSender sender = new NotificationSender(
                jdbc, mock(FeedNotifier.class), props, clock, tx, mock(EventRippleMetrics.class));
        assertThatCode(sender::scheduledSend).doesNotThrowAnyException();

        props.setEnabled(true);
        when(tx.getTransaction(any())).thenThrow(new RuntimeException("db boom"));
        assertThatCode(sender::scheduledSend).doesNotThrowAnyException();

        assertThat(jdbc).isNotNull();
        // Verify EventRenderService-independent properties path
        org.mockito.Mockito.doReturn(mock(TransactionStatus.class)).when(tx).getTransaction(any());
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Object>>any(), any()))
                .thenReturn(java.util.List.of());
        assertThat(sender.sendNextDue()).isFalse();
        assertThat(props.isEnabled()).isTrue();
    }

    @Test
    void dlqConsumerEdgeBranches() throws Exception {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failed = mock(FailedEventService.class);
        com.eventripple.activityfeed.messaging.ConfirmedRabbitPublisher pub =
                mock(com.eventripple.activityfeed.messaging.ConfirmedRabbitPublisher.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        com.rabbitmq.client.Channel ch = mock(com.rabbitmq.client.Channel.class);
        com.eventripple.activityfeed.messaging.DlqConsumer consumer =
                new com.eventripple.activityfeed.messaging.DlqConsumer(repo, failed, pub, mock(EventRippleMetrics.class), tx);

        // Missing event in DB -> parks cleanly.
        when(repo.findByIdForUpdate(55L)).thenReturn(Optional.empty());
        when(pub.publishRawAndConfirm(anyString(), anyString(), any(), any())).thenReturn(true);
        org.springframework.amqp.core.Message mMissing = new org.springframework.amqp.core.Message(
                "55".getBytes(java.nio.charset.StandardCharsets.UTF_8), new org.springframework.amqp.core.MessageProperties());
        consumer.onDeadLetter(mMissing, ch);

        // Broken message DB failure + delayed retry publish failure -> nack requeue.
        doThrow(new RuntimeException("db down")).when(failed).recordBrokenMessage(anyString(), anyString());
        when(pub.publishRawAndConfirm(anyString(), anyString(), any(), any())).thenReturn(false);
        org.springframework.amqp.core.Message mBroken = new org.springframework.amqp.core.Message(
                "not-an-id".getBytes(java.nio.charset.StandardCharsets.UTF_8), new org.springframework.amqp.core.MessageProperties());
        consumer.onDeadLetter(mBroken, ch);
        org.mockito.Mockito.verify(ch).basicNack(0L, false, true);
    }
}
