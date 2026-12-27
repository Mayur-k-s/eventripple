package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DlqConsumerUnitTest {

    @Test
    void whenDatabaseFailsSendsToDelayedDlqRetryInsteadOfTightRequeue() throws Exception {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failedEventService = mock(FailedEventService.class);
        ConfirmedRabbitPublisher publisher = mock(ConfirmedRabbitPublisher.class);
        EventRippleMetrics metrics = mock(EventRippleMetrics.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = mock(TransactionStatus.class);
        Channel channel = mock(Channel.class);

        when(txManager.getTransaction(any())).thenReturn(txStatus);
        when(repo.findByIdForUpdate(77L)).thenThrow(new RuntimeException("DB down"));
        when(publisher.publishRawAndConfirm(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_RETRY_ROUTING_KEY),
                any(),
                any()
        )).thenReturn(true);

        DlqConsumer consumer = new DlqConsumer(repo, failedEventService, publisher, metrics, txManager);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(5L);
        props.setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN);
        Message msg = new Message("77".getBytes(StandardCharsets.UTF_8), props);

        consumer.onDeadLetter(msg, channel);

        verify(publisher).publishRawAndConfirm(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_RETRY_ROUTING_KEY),
                any(),
                eq(MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
        );
        verify(channel).basicAck(5L, false);
        verify(channel, never()).basicNack(5L, false, true);
    }

    @Test
    void whenParkingPublishFailsForBrokenMessageSetsRecordedHeaderAndDelaysRetry() throws Exception {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failedEventService = mock(FailedEventService.class);
        ConfirmedRabbitPublisher publisher = mock(ConfirmedRabbitPublisher.class);
        EventRippleMetrics metrics = mock(EventRippleMetrics.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        Channel channel = mock(Channel.class);

        when(publisher.publishRawAndConfirm(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_PARKING_ROUTING_KEY),
                any(),
                any()
        )).thenReturn(false);
        when(publisher.publishRawAndConfirmWithHeader(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_RETRY_ROUTING_KEY),
                any(),
                any(),
                eq(DlqConsumer.RECORDED_HEADER),
                eq(Boolean.TRUE)
        )).thenReturn(true);

        DlqConsumer consumer = new DlqConsumer(repo, failedEventService, publisher, metrics, txManager);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(9L);
        props.setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN);
        Message msg = new Message("broken-not-an-id".getBytes(StandardCharsets.UTF_8), props);

        consumer.onDeadLetter(msg, channel);

        verify(failedEventService).recordBrokenMessage("broken-not-an-id", DlqConsumer.BROKEN_MESSAGE_REASON);
        verify(publisher).publishRawAndConfirmWithHeader(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_RETRY_ROUTING_KEY),
                any(),
                eq(MessageProperties.CONTENT_TYPE_TEXT_PLAIN),
                eq(DlqConsumer.RECORDED_HEADER),
                eq(Boolean.TRUE)
        );
        verify(channel).basicAck(9L, false);
        verify(channel, never()).basicNack(9L, false, true);
    }

    @Test
    void whenBrokenMessageAlreadyRecordedDoesNotInsertDuplicateRow() throws Exception {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failedEventService = mock(FailedEventService.class);
        ConfirmedRabbitPublisher publisher = mock(ConfirmedRabbitPublisher.class);
        EventRippleMetrics metrics = mock(EventRippleMetrics.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        Channel channel = mock(Channel.class);

        when(publisher.publishRawAndConfirm(
                eq(RabbitConfig.DLX_EXCHANGE),
                eq(RabbitConfig.DLQ_PARKING_ROUTING_KEY),
                any(),
                any()
        )).thenReturn(true);

        DlqConsumer consumer = new DlqConsumer(repo, failedEventService, publisher, metrics, txManager);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(12L);
        props.setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN);
        props.setHeader(DlqConsumer.RECORDED_HEADER, Boolean.TRUE);
        Message msg = new Message("broken-not-an-id".getBytes(StandardCharsets.UTF_8), props);

        consumer.onDeadLetter(msg, channel);

        verify(failedEventService, never()).recordBrokenMessage(any(), any());
        verify(channel).basicAck(12L, false);
    }
}
