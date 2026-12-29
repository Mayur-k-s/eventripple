package com.eventripple.activityfeed.auth.service;

import com.eventripple.activityfeed.common.TooManyRequestsException;
import com.eventripple.activityfeed.config.SecurityProperties;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory per-instance rate limiter for repeated failed logins and registrations.
 */
@Service
public class AuthRateLimitService {

    private static final int MAX_TRACKED_KEYS = 10_000;

    private final SecurityProperties properties;
    private final Clock clock;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public AuthRateLimitService(SecurityProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public void checkAllowed(String key) {
        int max = Math.max(1, properties.getAuthMaxFailuresPerWindow());
        long windowSeconds = Math.max(1L, properties.getAuthWindowSeconds());
        Instant now = Instant.now(clock);
        Instant cutoff = now.minusSeconds(windowSeconds);

        Deque<Instant> bucket = attempts.get(key);
        if (bucket == null) {
            return;
        }
        synchronized (bucket) {
            pruneOld(bucket, cutoff);
            if (bucket.size() >= max) {
                Instant oldest = bucket.peekFirst();
                long retryAfter = oldest == null
                        ? windowSeconds
                        : Math.max(1L, windowSeconds - (now.getEpochSecond() - oldest.getEpochSecond()));
                throw new TooManyRequestsException("Too many attempts. Please try again later.", retryAfter);
            }
        }
    }

    public void recordAttempt(String key) {
        long windowSeconds = Math.max(1L, properties.getAuthWindowSeconds());
        Instant now = Instant.now(clock);
        Instant cutoff = now.minusSeconds(windowSeconds);

        if (attempts.size() > MAX_TRACKED_KEYS && !attempts.containsKey(key)) {
            attempts.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    pruneOld(entry.getValue(), cutoff);
                    return entry.getValue().isEmpty();
                }
            });
        }

        Deque<Instant> bucket = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (bucket) {
            pruneOld(bucket, cutoff);
            bucket.addLast(now);
        }
    }

    public void reset(String key) {
        attempts.remove(key);
    }

    private void pruneOld(Deque<Instant> bucket, Instant cutoff) {
        while (!bucket.isEmpty() && !bucket.peekFirst().isAfter(cutoff)) {
            bucket.pollFirst();
        }
    }
}
