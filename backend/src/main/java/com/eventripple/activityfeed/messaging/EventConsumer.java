package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);

    private final EventRenderService eventRenderService;
    private final EventAttemptService eventAttemptService;
    private final ConfirmedRabbitPublisher publisher;
    private final EventRippleMetrics metrics;

    public EventConsumer(
            EventRenderService eventRenderService,
            EventAttemptService eventAttemptService,
            ConfirmedRabbitPublisher publisher,
            EventRippleMetrics metrics
    ) {
        this.eventRenderService = eventRenderService;
        this.eventAttemptService = eventAttemptService;
        this.publisher = publisher;
        this.metrics = metrics;
    }

    @RabbitListener(queues = RabbitConfig.EVENTS_WORK_QUEUE)
    public void onMessage(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String body = new String(message.getBody(), StandardCharsets.UTF_8).trim();

        long eventId;
        try {
            eventId = Long.parseLong(body);
        } catch (NumberFormatException ex) {
            log.warn("Invalid event message body; rejecting without requeue");
            channel.basicReject(deliveryTag, false);
            return;
        }

        try (var ignored = MDC.putCloseable("eventId", Long.toString(eventId))) {
            try {
                eventRenderService.process(eventId);
                channel.basicAck(deliveryTag, false);
            } catch (Exception ex) {
                metrics.recordProcessingFailure();
                handleFailure(eventId, deliveryTag, channel, ex);
            }
        }
    }

    private void handleFailure(long eventId, long deliveryTag, Channel channel, Exception error) throws IOException {
        EventAttemptService.AttemptOutcome outcome;
        try {
            outcome = eventAttemptService.recordFailure(eventId, error);
        } catch (Exception dbError) {
            log.warn("Could not record failure for eventId={}; sending to first retry queue without counting attempt: {}",
                    eventId, dbError.getClass().getSimpleName());
            publishOrNackRequeue(
                    RabbitConfig.RETRY_EXCHANGE,
                    RabbitConfig.RETRY_ROUTING_KEY_1,
                    eventId,
                    deliveryTag,
                    channel
            );
            return;
        }

        if (outcome.alreadyTerminal()) {
            channel.basicAck(deliveryTag, false);
            return;
        }

        if (outcome.markedFailed()) {
            log.warn("Event eventId={} failed permanently after {} attempts", eventId, outcome.attempts());
            publishOrNackRequeue(
                    RabbitConfig.DLX_EXCHANGE,
                    RabbitConfig.DLQ_ROUTING_KEY,
                    eventId,
                    deliveryTag,
                    channel
            );
        } else {
            String retryKey = retryRoutingKeyForAttempt(outcome.attempts());
            log.warn("Event eventId={} failed on attempt {}; scheduling retry {}",
                    eventId, outcome.attempts(), retryKey);
            publishOrNackRequeue(
                    RabbitConfig.RETRY_EXCHANGE,
                    retryKey,
                    eventId,
                    deliveryTag,
                    channel
            );
        }
    }

    private void publishOrNackRequeue(
            String exchange,
            String routingKey,
            long eventId,
            long deliveryTag,
            Channel channel
    ) throws IOException {
        boolean confirmed = publisher.publishAndConfirm(exchange, routingKey, eventId);
        if (confirmed) {
            channel.basicAck(deliveryTag, false);
        } else {
            log.warn("Publish to {}/{} for eventId={} was not confirmed; nacking with requeue",
                    exchange, routingKey, eventId);
            channel.basicNack(deliveryTag, false, true);
        }
    }

    private String retryRoutingKeyForAttempt(int attempt) {
        return switch (attempt) {
            case 1 -> RabbitConfig.RETRY_ROUTING_KEY_1;
            case 2 -> RabbitConfig.RETRY_ROUTING_KEY_2;
            default -> RabbitConfig.RETRY_ROUTING_KEY_3;
        };
    }
}
