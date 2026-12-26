package com.eventripple.activityfeed.feed.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

public record FeedCursor(Instant occurredAt, long id) {

    public String encode() {
        String raw = occurredAt.toEpochMilli() + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static FeedCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            throw new IllegalArgumentException("cursor must not be blank");
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int sep = raw.indexOf(':');
            if (sep <= 0 || sep == raw.length() - 1 || raw.indexOf(':', sep + 1) != -1) {
                throw new IllegalArgumentException("Invalid cursor");
            }
            long epochMillis = Long.parseLong(raw.substring(0, sep));
            long id = Long.parseLong(raw.substring(sep + 1));
            if (epochMillis < 0 || id <= 0) {
                throw new IllegalArgumentException("Invalid cursor");
            }
            return new FeedCursor(Instant.ofEpochMilli(epochMillis), id);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid cursor");
        }
    }
}
