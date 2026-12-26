package com.eventripple.activityfeed.feed.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

public record FeedFilter(
        String type,
        String source,
        String actorId,
        String actor,
        Instant from,
        Instant to
) {
    public static FeedFilter fromParams(
            String type,
            String source,
            String actorId,
            String actor,
            String fromRaw,
            String toRaw
    ) {
        String cleanType = normalize(type);
        String cleanSource = normalize(source);
        String cleanActorId = normalize(actorId);
        String cleanActor = normalize(actor);

        if (cleanActorId != null && cleanActor != null) {
            throw new IllegalArgumentException("Provide either actorId or actor, not both");
        }

        Instant from = parseOffsetTimestamp(fromRaw, "from");
        Instant to = parseOffsetTimestamp(toRaw, "to");
        if (from != null && to != null && !from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }

        return new FeedFilter(cleanType, cleanSource, cleanActorId, cleanActor, from, to);
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static Instant parseOffsetTimestamp(String raw, String name) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(name + " must be a valid ISO-8601 timestamp with offset");
        }
    }
}
