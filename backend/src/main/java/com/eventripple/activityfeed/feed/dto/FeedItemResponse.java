package com.eventripple.activityfeed.feed.dto;

import java.time.Instant;

public record FeedItemResponse(
        Long id,
        Long eventId,
        Instant occurredAt,
        String source,
        String type,
        String actor,
        String actorId,
        String subject,
        String renderedText,
        String icon,
        boolean notable
) {
}
