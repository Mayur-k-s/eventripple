package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventConsumerUnitTest {

    @Test
    void whenRecordingAttemptFailsSendsToFirstRetryQueueWithoutCountingAndAcks() throws Exception {
        EventRenderService renderService = mock(EventRenderService.class);
        EventAttemptService attemptService = mock(EventAttemptService.class);
        ConfirmedRabbitPublisher publisher = mock(ConfirmedRabbitPublisher.class);
        Channel channel = mock(Channel.class);

        EventConsumer consumer = new EventConsumer(renderService, attemptService, publisher, mock(EventRippleMetrics.class));

        doThrow(new RuntimeException("DB down")).when(renderService).process(42L);
        when(attemptService.recordFailure(eq(42L), any())).thenThrow(new RuntimeException("DB still down"));
        when(publisher.publishAndConfirm(RabbitConfig.RETRY_EXCHANGE, RabbitConfig.RETRY_ROUTING_KEY_1, 42L))
                .thenReturn(true);

        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(7L);
        Message message = new Message("42".getBytes(StandardCharsets.UTF_8), props);

        consumer.onMessage(message, channel);

        verify(publisher).publishAndConfirm(RabbitConfig.RETRY_EXCHANGE, RabbitConfig.RETRY_ROUTING_KEY_1, 42L);
        verify(channel).basicAck(7L, false);
        verify(channel, never()).basicNack(anyLong(), eq(false), eq(true));
    }

    @Test
    void whenRetryPublishIsNotConfirmedNacksWithRequeue() throws Exception {
        EventRenderService renderService = mock(EventRenderService.class);
        EventAttemptService attemptService = mock(EventAttemptService.class);
        ConfirmedRabbitPublisher publisher = mock(ConfirmedRabbitPublisher.class);
        Channel channel = mock(Channel.class);

        EventConsumer consumer = new EventConsumer(renderService, attemptService, publisher, mock(EventRippleMetrics.class));

        doThrow(new RuntimeException("boom")).when(renderService).process(99L);
        when(attemptService.recordFailure(eq(99L), any()))
                .thenReturn(new EventAttemptService.AttemptOutcome(1, false, false));
        when(publisher.publishAndConfirm(RabbitConfig.RETRY_EXCHANGE, RabbitConfig.RETRY_ROUTING_KEY_1, 99L))
                .thenReturn(false);

        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(12L);
        Message message = new Message("99".getBytes(StandardCharsets.UTF_8), props);

        consumer.onMessage(message, channel);

        verify(channel).basicNack(12L, false, true);
        verify(channel, never()).basicAck(anyLong(), eq(false));
    }
}
