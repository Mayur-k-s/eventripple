package com.eventripple.activityfeed.feed.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

/**
 * Consumes from this instance's exclusive auto-delete fanout queue and enqueues
 * payloads non-blockingly onto every connected SSE client's own queue.
 */
@Component
public class FeedLiveConsumer {

    private static final Logger log = LoggerFactory.getLogger(FeedLiveConsumer.class);

    private final FeedStreamRegistry registry;
    private final ObjectMapper objectMapper;

    public FeedLiveConsumer(FeedStreamRegistry registry, ObjectMapper objectMapper) {
        this.registry = registry;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = "#{feedLiveQueue.name}", ackMode = "AUTO")
    public void onMessage(Message message) {
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(json);
            String eventId = root.hasNonNull("id") ? root.get("id").asString() : "";
            registry.broadcast(eventId, json);
        } catch (Exception ex) {
            log.warn("Ignoring malformed live SSE fanout message: {}", ex.getClass().getSimpleName());
        }
    }
}