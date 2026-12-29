package com.eventripple.producer.auth.service;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProducerRateLimitService {

    private static final int MAX_ATTEMPTS = 5;
    private static final long WINDOW_SECONDS = 60L;

    private final Clock clock;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public ProducerRateLimitService(Clock clock) {
        this.clock = clock;
    }

    public void checkAllowed(String key) {
        Instant now = Instant.now(clock);
        Instant cutoff = now.minusSeconds(WINDOW_SECONDS);
        Deque<Instant> bucket = attempts.get(key);
        if (bucket == null) {
            return;
        }
        synchronized (bucket) {
            prune(bucket, cutoff);
            if (bucket.size() >= MAX_ATTEMPTS) {
                Instant oldest = bucket.peekFirst();
                long retryAfter = oldest == null
                        ? WINDOW_SECONDS
                        : Math.max(1L, WINDOW_SECONDS - (now.getEpochSecond() - oldest.getEpochSecond()));
                throw new RateLimitExceededException("Too many attempts. Please try again later.", retryAfter);
            }
        }
    }

    public void recordAttempt(String key) {
        Instant now = Instant.now(clock);
        Instant cutoff = now.minusSeconds(WINDOW_SECONDS);
        Deque<Instant> bucket = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (bucket) {
            prune(bucket, cutoff);
            bucket.addLast(now);
        }
    }

    public void reset(String key) {
        attempts.remove(key);
    }

    private void prune(Deque<Instant> bucket, Instant cutoff) {
        while (!bucket.isEmpty() && !bucket.peekFirst().isAfter(cutoff)) {
            bucket.pollFirst();
        }
    }

    public static class RateLimitExceededException extends RuntimeException {
        private final long retryAfterSeconds;

        public RateLimitExceededException(String message, long retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
