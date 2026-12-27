package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.common.ServiceUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedStreamRegistryTest {

    @Test
    void blockedSlowClientDoesNotStallFastClientAndGetsEvicted() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T07:00:00Z"), ZoneOffset.UTC);
        SseProperties props = new SseProperties();
        props.setClientQueueCapacity(2);
        props.setMaxConnections(10);

        FeedStreamRegistry registry = new FeedStreamRegistry(props, clock);
        try {
            CountDownLatch slowEnteredSend = new CountDownLatch(1);
            CountDownLatch slowInterrupted = new CountDownLatch(1);
            CountDownLatch releaseSlow = new CountDownLatch(1);
            AtomicBoolean slowFirst = new AtomicBoolean(true);

            CountDownLatch fastGotEvent1 = new CountDownLatch(1);
            CountDownLatch fastGotEvent2 = new CountDownLatch(1);
            CountDownLatch fastGotEvent3 = new CountDownLatch(1);
            CountDownLatch fastGotHeartbeat = new CountDownLatch(1);
            List<String> fastPayloads = Collections.synchronizedList(new ArrayList<>());

            // Slow client: genuinely blocks inside emitter.send() on the first frame.
            registry.register(clock.instant().plusSeconds(60), timeout -> new SseEmitter(timeout) {
                @Override
                public void send(SseEventBuilder builder) throws IOException {
                    if (slowFirst.compareAndSet(true, false)) {
                        slowEnteredSend.countDown();
                        try {
                            releaseSlow.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            slowInterrupted.countDown();
                            Thread.currentThread().interrupt();
                            throw new IOException("interrupted", ex);
                        }
                    }
                }
            });

            // Fast client: records every delivered event and heartbeat.
            registry.register(clock.instant().plusSeconds(60), timeout -> new SseEmitter(timeout) {
                @Override
                public void send(SseEventBuilder builder) {
                    String built = builder.build().stream()
                            .map(part -> String.valueOf(part.getData()))
                            .collect(java.util.stream.Collectors.joining());
                    fastPayloads.add(built);
                    if (built.contains("evt-1")) fastGotEvent1.countDown();
                    if (built.contains("evt-2")) fastGotEvent2.countDown();
                    if (built.contains("evt-3")) fastGotEvent3.countDown();
                    if (built.contains("heartbeat")) fastGotHeartbeat.countDown();
                }
            });

            assertThat(slowEnteredSend.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(registry.activeConnections()).isEqualTo(2);

            // While slow client is genuinely blocked inside send(), push 3 events + heartbeat one by one.
            // Fast client drains each immediately; slow client's queue (capacity=2) fills and evicts ONLY it.
            registry.broadcast("1", "{\"id\":1,\"tag\":\"evt-1\"}");
            assertThat(fastGotEvent1.await(3, TimeUnit.SECONDS)).isTrue();
            registry.broadcast("2", "{\"id\":2,\"tag\":\"evt-2\"}");
            assertThat(fastGotEvent2.await(3, TimeUnit.SECONDS)).isTrue();
            registry.broadcast("3", "{\"id\":3,\"tag\":\"evt-3\"}");
            assertThat(fastGotEvent3.await(3, TimeUnit.SECONDS)).isTrue();
            registry.sendHeartbeatsAndPruneExpired();
            assertThat(fastGotHeartbeat.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(slowInterrupted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(registry.activeConnections()).isEqualTo(1);
            assertThat(fastPayloads).hasSizeGreaterThanOrEqualTo(4);
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void enforcesMaxConnectionsLimitAndFreesSlotOnClose() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T07:00:00Z"), ZoneOffset.UTC);
        SseProperties props = new SseProperties();
        props.setMaxConnections(2);

        FeedStreamRegistry registry = new FeedStreamRegistry(props, clock);
        try {
            AtomicReference<Runnable> firstCompletion = new AtomicReference<>();
            registry.register(clock.instant().plusSeconds(60), timeout -> new SseEmitter(timeout) {
                @Override
                public synchronized void onCompletion(Runnable callback) {
                    firstCompletion.set(callback);
                }

                @Override
                public void send(SseEventBuilder builder) {
                    // no-op
                }
            });
            registry.register(clock.instant().plusSeconds(60), timeout -> new SseEmitter(timeout) {
                @Override
                public void send(SseEventBuilder builder) {
                    // no-op
                }
            });

            assertThat(registry.activeConnections()).isEqualTo(2);
            assertThatThrownBy(() -> registry.register(clock.instant().plusSeconds(60)))
                    .isInstanceOf(ServiceUnavailableException.class);

            firstCompletion.get().run();
            assertThat(registry.activeConnections()).isEqualTo(1);

            registry.register(clock.instant().plusSeconds(60), timeout -> new SseEmitter(timeout) {
                @Override
                public void send(SseEventBuilder builder) {
                    // no-op
                }
            });
            assertThat(registry.activeConnections()).isEqualTo(2);
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void prunesExpiredConnectionsOnHeartbeatTick() throws Exception {
        Instant start = Instant.parse("2026-12-27T07:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(start);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return current.get();
            }
        };

        SseProperties props = new SseProperties();
        props.setMaxConnections(5);
        FeedStreamRegistry registry = new FeedStreamRegistry(props, mutableClock);
        try {
            CountDownLatch completed = new CountDownLatch(1);
            registry.register(start.plusSeconds(10), timeout -> new SseEmitter(timeout) {
                @Override
                public void send(SseEventBuilder builder) {
                    // no-op
                }

                @Override
                public void complete() {
                    completed.countDown();
                }
            });
            assertThat(registry.activeConnections()).isEqualTo(1);

            current.set(start.plusSeconds(11));
            registry.sendHeartbeatsAndPruneExpired();

            assertThat(completed.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(registry.activeConnections()).isZero();
        } finally {
            registry.shutdown();
        }
    }
}
