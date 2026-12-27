package com.eventripple.activityfeed.feed.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Owns a single SSE client's bounded frame queue and dedicated writer virtual thread.
 */
final class SseClientConnection {

    private static final Logger log = LoggerFactory.getLogger(SseClientConnection.class);

    sealed interface SseFrame permits EventFrame, CommentFrame, CloseFrame {
    }

    record EventFrame(String id, String json) implements SseFrame {
    }

    record CommentFrame(String comment) implements SseFrame {
    }

    record CloseFrame() implements SseFrame {
    }

    private final String id;
    private final SseEmitter emitter;
    private final Instant expiresAt;
    private final ArrayBlockingQueue<SseFrame> queue;
    private final Clock clock;
    private final Consumer<String> onDetach;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile Thread writerThread;

    SseClientConnection(
            String id,
            SseEmitter emitter,
            Instant expiresAt,
            int queueCapacity,
            Clock clock,
            Consumer<String> onDetach
    ) {
        this.id = id;
        this.emitter = emitter;
        this.expiresAt = expiresAt;
        this.queue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
        this.clock = clock;
        this.onDetach = onDetach;
    }

    Instant expiresAt() {
        return expiresAt;
    }

    void start() {
        this.writerThread = Thread.ofVirtual()
                .name("sse-client-" + id)
                .start(this::runWriter);
    }

    void enqueue(SseFrame frame) {
        if (closed.get()) {
            return;
        }
        if (!queue.offer(frame)) {
            log.warn("Evicting slow SSE client id={}: bounded queue full", id);
            closeImmediately();
        }
    }

    void closeExpired(SseFrame closeFrame) {
        if (closed.get()) {
            return;
        }
        // Detach right away so no further events are offered, then ask writer to complete.
        onDetach.accept(id);
        if (!queue.offer(closeFrame)) {
            closeImmediately();
        } else {
            closed.set(true);
        }
    }

    void closeImmediately() {
        if (closed.compareAndSet(false, true)) {
            onDetach.accept(id);
            queue.clear();
            Thread t = writerThread;
            if (t != null) {
                t.interrupt();
            }
        }
    }

    void markClosedAndDetach() {
        if (closed.compareAndSet(false, true)) {
            onDetach.accept(id);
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
                if (frame instanceof CloseFrame || closed.get() || !Instant.now(clock).isBefore(expiresAt)) {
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
            onDetach.accept(id);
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
