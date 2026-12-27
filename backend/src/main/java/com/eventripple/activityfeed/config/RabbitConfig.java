package com.eventripple.activityfeed.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.UUID;

@Configuration
@EnableConfigurationProperties(MessagingProperties.class)
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "eventripple.events";
    public static final String EVENTS_WORK_QUEUE = "eventripple.events.work";
    public static final String EVENTS_ROUTING_KEY = "event.created";

    public static final String RETRY_EXCHANGE = "eventripple.events.retry";
    public static final String RETRY_QUEUE_1 = "eventripple.events.retry.1";
    public static final String RETRY_QUEUE_2 = "eventripple.events.retry.2";
    public static final String RETRY_QUEUE_3 = "eventripple.events.retry.3";
    public static final String RETRY_ROUTING_KEY_1 = "retry.1";
    public static final String RETRY_ROUTING_KEY_2 = "retry.2";
    public static final String RETRY_ROUTING_KEY_3 = "retry.3";

    public static final String DLX_EXCHANGE = "eventripple.events.dlx";
    public static final String DLQ_QUEUE = "eventripple.events.dlq";
    public static final String DLQ_ROUTING_KEY = "event.failed";
    public static final String DLQ_PARKING_QUEUE = "eventripple.events.dlq.parking";
    public static final String DLQ_PARKING_ROUTING_KEY = "event.parking";
    public static final String DLQ_RETRY_QUEUE = "eventripple.events.dlq.retry";
    public static final String DLQ_RETRY_ROUTING_KEY = "event.dlq.retry";

    public static final String FEED_LIVE_EXCHANGE = "eventripple.feed.live";

    @Bean
    public DirectExchange eventsExchange() {
        return new DirectExchange(EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public Queue eventsWorkQueue(MessagingProperties properties) {
        return QueueBuilder.durable(EVENTS_WORK_QUEUE)
                .quorum()
                .deliveryLimit(properties.getWorkDeliveryLimit())
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(DLQ_ROUTING_KEY)
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .withArgument("x-overflow", "reject-publish")
                .build();
    }

    @Bean
    public Binding eventsWorkBinding(Queue eventsWorkQueue, DirectExchange eventsExchange) {
        return BindingBuilder.bind(eventsWorkQueue).to(eventsExchange).with(EVENTS_ROUTING_KEY);
    }

    @Bean
    public DirectExchange retryExchange() {
        return new DirectExchange(RETRY_EXCHANGE, true, false);
    }

    @Bean
    public Queue retryQueue1(MessagingProperties properties) {
        return buildRetryQueue(RETRY_QUEUE_1, retryDelay(properties.getRetryDelaysMs(), 0, 5000L));
    }

    @Bean
    public Queue retryQueue2(MessagingProperties properties) {
        return buildRetryQueue(RETRY_QUEUE_2, retryDelay(properties.getRetryDelaysMs(), 1, 30000L));
    }

    @Bean
    public Queue retryQueue3(MessagingProperties properties) {
        return buildRetryQueue(RETRY_QUEUE_3, retryDelay(properties.getRetryDelaysMs(), 2, 120000L));
    }

    @Bean
    public Binding retryBinding1(Queue retryQueue1, DirectExchange retryExchange) {
        return BindingBuilder.bind(retryQueue1).to(retryExchange).with(RETRY_ROUTING_KEY_1);
    }

    @Bean
    public Binding retryBinding2(Queue retryQueue2, DirectExchange retryExchange) {
        return BindingBuilder.bind(retryQueue2).to(retryExchange).with(RETRY_ROUTING_KEY_2);
    }

    @Bean
    public Binding retryBinding3(Queue retryQueue3, DirectExchange retryExchange) {
        return BindingBuilder.bind(retryQueue3).to(retryExchange).with(RETRY_ROUTING_KEY_3);
    }

    @Bean
    public DirectExchange dlxExchange() {
        return new DirectExchange(DLX_EXCHANGE, true, false);
    }

    @Bean
    public Queue dlqQueue() {
        return QueueBuilder.durable(DLQ_QUEUE)
                .quorum()
                .deliveryLimit(-1)
                .build();
    }

    @Bean
    public Binding dlqBinding(Queue dlqQueue, DirectExchange dlxExchange) {
        return BindingBuilder.bind(dlqQueue).to(dlxExchange).with(DLQ_ROUTING_KEY);
    }

    @Bean
    public Queue dlqParkingQueue() {
        return QueueBuilder.durable(DLQ_PARKING_QUEUE)
                .quorum()
                .deliveryLimit(-1)
                .build();
    }

    @Bean
    public Binding dlqParkingBinding(Queue dlqParkingQueue, DirectExchange dlxExchange) {
        return BindingBuilder.bind(dlqParkingQueue).to(dlxExchange).with(DLQ_PARKING_ROUTING_KEY);
    }

    @Bean
    public Queue dlqRetryQueue(MessagingProperties properties) {
        return QueueBuilder.durable(DLQ_RETRY_QUEUE)
                .quorum()
                .withArgument("x-message-ttl", properties.getDlqRetryDelayMs())
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(DLQ_ROUTING_KEY)
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .withArgument("x-overflow", "reject-publish")
                .build();
    }

    @Bean
    public Binding dlqRetryBinding(Queue dlqRetryQueue, DirectExchange dlxExchange) {
        return BindingBuilder.bind(dlqRetryQueue).to(dlxExchange).with(DLQ_RETRY_ROUTING_KEY);
    }

    @Bean
    public FanoutExchange feedLiveExchange() {
        return new FanoutExchange(FEED_LIVE_EXCHANGE, true, false);
    }

    @Bean
    public Queue feedLiveQueue() {
        return QueueBuilder.nonDurable("eventripple.feed.live." + UUID.randomUUID())
                .exclusive()
                .autoDelete()
                .build();
    }

    @Bean
    public Binding feedLiveBinding(Queue feedLiveQueue, FanoutExchange feedLiveExchange) {
        return BindingBuilder.bind(feedLiveQueue).to(feedLiveExchange);
    }

    private Queue buildRetryQueue(String name, long ttlMs) {
        return QueueBuilder.durable(name)
                .quorum()
                .withArgument("x-message-ttl", ttlMs)
                .deadLetterExchange(EVENTS_EXCHANGE)
                .deadLetterRoutingKey(EVENTS_ROUTING_KEY)
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .withArgument("x-overflow", "reject-publish")
                .build();
    }

    private long retryDelay(List<Long> delays, int index, long fallback) {
        if (delays == null || index >= delays.size() || delays.get(index) == null) {
            return fallback;
        }
        return delays.get(index);
    }
}
