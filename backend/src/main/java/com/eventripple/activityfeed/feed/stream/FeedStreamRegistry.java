package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.common.ServiceUnavailableException;
import com.eventripple.activityfeed.feed.stream.SseClientConnection.CloseFrame;
import com.eventripple.activityfeed.feed.stream.SseClientConnection.CommentFrame;
import com.eventripple.activityfeed.feed.stream.SseClientConnection.EventFrame;
import com.eventripple.activityfeed.feed.stream.SseClientConnection.SseFrame;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;

/**
 * Manages open SSE connections for a single app instance.
 *
 * <p>Each client owns a {@link SseClientConnection} with a bounded queue and a dedicated
 * virtual thread that is the sole writer calling {@link SseEmitter#send}. A blocked write
 * can stall only that client's virtual thread. Once its queue fills, the client is evicted
 * without blocking other clients, the heartbeat scheduler, the RabbitMQ fanout consumer,
 * or the event worker.
 *
 * <p>SSE {@code id} is strictly a wire hint, not a recovery watermark, because database IDs
 * can commit out of order. On reconnect, clients call {@code GET /api/feed/updates} using
 * their last watermark from {@code /api/feed} or {@code /api/feed/updates} and ignore IDs
 * they have already seen.
 */
@Component
@EnableConfigurationProperties(SseProperties.class)
public class FeedStreamRegistry {

    private static final SseFrame CONNECTED_FRAME = new CommentFrame("connected");
    private static final SseFrame HEARTBEAT_FRAME = new CommentFrame("heartbeat");
    private static final SseFrame CLOSE_FRAME = new CloseFrame();

    private final SseProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, SseClientConnection> clients = new ConcurrentHashMap<>();
    private final AtomicInteger activeCount = new AtomicInteger();
    private final ScheduledExecutorService heartbeatScheduler;

    public FeedStreamRegistry(SseProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("sse-heartbeat").factory()
        );
        if (properties.isEnabled() && properties.getHeartbeatIntervalMs() > 0) {
            long intervalMs = properties.getHeartbeatIntervalMs();
            this.heartbeatScheduler.scheduleWithFixedDelay(
                    this::sendHeartbeatsAndPruneExpired,
                    intervalMs,
                    intervalMs,
                    TimeUnit.MILLISECONDS
            );
        }
    }

    public SseEmitter register(Instant tokenExpiresAt) {
        return register(tokenExpiresAt, SseEmitter::new);
    }

    SseEmitter register(Instant tokenExpiresAt, LongFunction<SseEmitter> emitterFactory) {
        if (!properties.isEnabled()) {
            throw new ServiceUnavailableException("Live SSE stream is disabled");
        }
        long remainingMs = Duration.between(Instant.now(clock), tokenExpiresAt).toMillis();
        if (remainingMs <= 0) {
            throw new IllegalArgumentException("JWT token has expired");
        }
        if (!tryAcquireSlot()) {
            throw new ServiceUnavailableException("Maximum SSE connections reached");
        }

        String clientId = UUID.randomUUID().toString();
        SseEmitter emitter = emitterFactory.apply(remainingMs);
        SseClientConnection client = new SseClientConnection(
                clientId,
                emitter,
                tokenExpiresAt,
                properties.getClientQueueCapacity(),
                clock,
                this::detach
        );
        clients.put(clientId, client);

        emitter.onCompletion(client::markClosedAndDetach);
        emitter.onTimeout(client::markClosedAndDetach);
        emitter.onError(ex -> client.markClosedAndDetach());

        client.start();
        // Flush response headers immediately so fetch/HttpClient readers see 200 OK right away.
        client.enqueue(CONNECTED_FRAME);
        return emitter;
    }

    public void broadcast(String eventId, String payloadJson) {
        if (!properties.isEnabled() || clients.isEmpty()) {
            return;
        }
        SseFrame frame = new EventFrame(eventId, payloadJson);
        for (SseClientConnection client : clients.values()) {
            client.enqueue(frame);
        }
    }

    public void sendHeartbeatsAndPruneExpired() {
        if (clients.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        for (SseClientConnection client : clients.values()) {
            if (!now.isBefore(client.expiresAt())) {
                client.closeExpired(CLOSE_FRAME);
            } else {
                client.enqueue(HEARTBEAT_FRAME);
            }
        }
    }

    public int activeConnections() {
        return activeCount.get();
    }

    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
        for (SseClientConnection client : clients.values()) {
            client.closeImmediately();
        }
    }

    private boolean tryAcquireSlot() {
        int max = properties.getMaxConnections();
        while (true) {
            int current = activeCount.get();
            if (current >= max) {
                return false;
            }
            if (activeCount.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private void detach(String clientId) {
        if (clients.remove(clientId) != null) {
            activeCount.decrementAndGet();
        }
    }
}