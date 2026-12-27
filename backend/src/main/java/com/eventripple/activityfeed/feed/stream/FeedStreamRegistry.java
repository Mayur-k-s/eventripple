package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.common.ServiceUnavailableException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;

/**
 * Manages open SSE connections for a single app instance.
 *
 * <p>Each client owns:
 * <ul>
 *   <li>a bounded {@link ArrayBlockingQueue} carrying events, heartbeats, and close signals;</li>
 *   <li>a dedicated virtual thread that is the sole writer calling {@link SseEmitter#send}.</li>
 * </ul>
 * A blocked write can therefore stall only that client's virtual thread. Once its bounded
 * queue fills, the client is removed and interrupted without blocking other clients, the
 * heartbeat scheduler, the RabbitMQ fanout consumer, or the event worker.
 *
 * <p>SSE {@code id} is strictly a wire hint, not a recovery watermark, because database IDs
 * can commit out of order. On reconnect, clients call {@code GET /api/feed/updates} using
 * their last watermark from {@code /api/feed} or {@code /api/feed/updates} and ignore IDs
 * they have already seen.
 */
@Component
@EnableConfigurationProperties(SseProperties.class)
public class FeedStreamRegistry {

    private static final Logger log = LoggerFactory.getLogger(FeedStreamRegistry.class);
    private static final SseFrame CONNECTED_FRAME = new CommentFrame("connected");
    private static final SseFrame HEARTBEAT_FRAME = new CommentFrame("heartbeat");
    private static final SseFrame CLOSE_FRAME = new CloseFrame();

    private final SseProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, SseClient> clients = new ConcurrentHashMap<>();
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
        SseClient client = new SseClient(
                clientId,
                emitter,
                tokenExpiresAt,
                properties.getClientQueueCapacity()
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
        for (SseClient client : clients.values()) {
            client.enqueue(frame);
        }
    }

    public void sendHeartbeatsAndPruneExpired() {
        if (clients.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        for (SseClient client : clients.values()) {
            if (!now.isBefore(client.expiresAt)) {
                client.closeExpired();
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
        for (SseClient client : clients.values()) {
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

    private sealed interface SseFrame permits EventFrame, CommentFrame, CloseFrame {
    }

    private record EventFrame(String id, String json) implements SseFrame {
    }

    private record CommentFrame(String comment) implements SseFrame {
    }

    private record CloseFrame() implements SseFrame {
    }

    private final class SseClient {
        private final String id;
        private final SseEmitter emitter;
        private final Instant expiresAt;
        private final ArrayBlockingQueue<SseFrame> queue;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private volatile Thread writerThread;

        private SseClient(String id, SseEmitter emitter, Instant expiresAt, int queueCapacity) {
            this.id = id;
            this.emitter = emitter;
            this.expiresAt = expiresAt;
            this.queue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
        }

        private void start() {
            this.writerThread = Thread.ofVirtual()
                    .name("sse-client-" + id)
                    .start(this::runWriter);
        }

        private void enqueue(SseFrame frame) {
            if (closed.get()) {
                return;
            }
            if (!queue.offer(frame)) {
                log.warn("Evicting slow SSE client id={}: bounded queue full", id);
                closeImmediately();
            }
        }

        private void closeExpired() {
            if (closed.get()) {
                return;
            }
            // Detach right away so no further events are offered, then ask writer to complete.
            detach(id);
            if (!queue.offer(CLOSE_FRAME)) {
                closeImmediately();
            } else {
                closed.set(true);
            }
        }

        private void closeImmediately() {
            if (closed.compareAndSet(false, true)) {
                detach(id);
                queue.clear();
                Thread t = writerThread;
                if (t != null) {
                    t.interrupt();
                }
            }
        }

        private void markClosedAndDetach() {
            if (closed.compareAndSet(false, true)) {
                detach(id);
                queue.clear();
                Thread t = writerThread;
                if (t != null && t != Thread.currentThread()) {
                    t.interrupt();
                }
            }
        }

        private void runWriter() {
            try {
                while (true) {
                    SseFrame frame = queue.take();
                    if (frame instanceof CloseFrame) {
                        completeQuietly();
                        return;
                    }
                    if (closed.get()) {
                        completeQuietly();
                        return;
                    }
                    if (!Instant.now(clock).isBefore(expiresAt)) {
                        completeQuietly();
                        return;
                    }
                    writeFrame(frame);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                completeQuietly();
            } catch (Exception ex) {
                log.debug("Closing SSE client id={} after write error: {} ({})",
                        id, ex.getClass().getSimpleName(), ex.getMessage());
                completeWithErrorQuietly(ex);
            } finally {
                closed.set(true);
                detach(id);
                queue.clear();
            }
        }

        private void writeFrame(SseFrame frame) throws Exception {
            if (frame instanceof CommentFrame comment) {
                emitter.send(SseEmitter.event().comment(comment.comment()));
            } else if (frame instanceof EventFrame event) {
                emitter.send(SseEmitter.event()
                        .name("feed_item")
                        .id(event.id())
                        .data(event.json(), MediaType.APPLICATION_JSON));
            }
        }

        private void completeQuietly() {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // Connection already closed.
            }
        }

        private void completeWithErrorQuietly(Exception ex) {
            try {
                emitter.completeWithError(ex);
            } catch (Exception ignored) {
                // Connection already closed.
            }
        }
    }
}