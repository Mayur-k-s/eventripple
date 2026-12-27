package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

/**
 * Publishes live feed hints to the RabbitMQ fanout exchange strictly AFTER_COMMIT.
 * Any failure is logged and swallowed so live pushes never fail or retry event processing.
 */
@Component
public class FeedLivePublisher {

    private static final Logger log = LoggerFactory.getLogger(FeedLivePublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final SseProperties properties;

    public FeedLivePublisher(
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            SseProperties properties
    ) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onFeedItemCreated(FeedItemCreatedEvent event) {
        if (!properties.isEnabled()) {
            return;
        }
        publish(event);
    }

    public void publish(FeedItemCreatedEvent event) {
        try {
            byte[] body = objectMapper.writeValueAsString(event.item()).getBytes(StandardCharsets.UTF_8);
            Message message = MessageBuilder.withBody(body)
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setDeliveryMode(MessageDeliveryMode.NON_PERSISTENT)
                    .build();
            rabbitTemplate.send(RabbitConfig.FEED_LIVE_EXCHANGE, "", message);
        } catch (Exception ex) {
            log.warn("Failed to publish live SSE notification for feed item id={}: {}",
                    event.item().id(), ex.getClass().getSimpleName());
        }
    }
}