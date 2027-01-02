package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class ConfirmedRabbitPublisher {

    private static final Logger log = LoggerFactory.getLogger(ConfirmedRabbitPublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final MessagingProperties properties;

    public ConfirmedRabbitPublisher(RabbitTemplate rabbitTemplate, MessagingProperties properties) {
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
    }

    public CorrelationData sendAsync(String exchange, String routingKey, long eventId) {
        Message message = MessageBuilder
                .withBody(Long.toString(eventId).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.send(exchange, routingKey, message, correlationData);
        return correlationData;
    }

    public CorrelationData sendAsyncRaw(String exchange, String routingKey, byte[] body, String contentType) {
        Message message = MessageBuilder
                .withBody(body)
                .setContentType(contentType != null ? contentType : MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.send(exchange, routingKey, message, correlationData);
        return correlationData;
    }

    public boolean awaitConfirm(CorrelationData correlationData, long deadlineNanos) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0) {
            return false;
        }
        try {
            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(remainingNanos, TimeUnit.NANOSECONDS);
            return confirm != null && confirm.ack() && correlationData.getReturned() == null;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while waiting for RabbitMQ publisher confirm", ex);
            return false;
        } catch (Exception ex) {
            log.warn("Failed while waiting for RabbitMQ publisher confirm", ex);
            return false;
        }
    }

    public CorrelationData sendAsyncRaw(
            String exchange,
            String routingKey,
            byte[] body,
            String contentType,
            String headerName,
            Object headerValue
    ) {
        var builder = MessageBuilder
                .withBody(body)
                .setContentType(contentType != null ? contentType : MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (headerName != null && headerValue != null) {
            builder.setHeader(headerName, headerValue);
        }
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.send(exchange, routingKey, builder.build(), correlationData);
        return correlationData;
    }

    public boolean publishRawAndConfirm(String exchange, String routingKey, byte[] body, String contentType) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(properties.getConfirmTimeoutMs());
        try {
            CorrelationData correlationData = sendAsyncRaw(exchange, routingKey, body, contentType);
            return awaitConfirm(correlationData, deadlineNanos);
        } catch (Exception ex) {
            log.warn("Failed to publish raw message to exchange={} routingKey={}", exchange, routingKey, ex);
            return false;
        }
    }

    public boolean publishRawAndConfirmWithHeader(
            String exchange,
            String routingKey,
            byte[] body,
            String contentType,
            String headerName,
            Object headerValue
    ) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(properties.getConfirmTimeoutMs());
        try {
            CorrelationData correlationData = sendAsyncRaw(
                    exchange, routingKey, body, contentType, headerName, headerValue
            );
            return awaitConfirm(correlationData, deadlineNanos);
        } catch (Exception ex) {
            log.warn("Failed to publish raw message with header to exchange={} routingKey={}", exchange, routingKey, ex);
            return false;
        }
    }

    public boolean publishAndConfirm(String exchange, String routingKey, long eventId) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(properties.getConfirmTimeoutMs());
        try {
            CorrelationData correlationData = sendAsync(exchange, routingKey, eventId);
            return awaitConfirm(correlationData, deadlineNanos);
        } catch (Exception ex) {
            log.warn("Failed to publish eventId={} to exchange={} routingKey={}", eventId, exchange, routingKey, ex);
            return false;
        }
    }
}
