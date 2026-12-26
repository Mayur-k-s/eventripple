package com.eventripple.activityfeed.template.dto;

import java.time.Instant;

public record FeedTemplateResponse(
        Long id,
        String eventType,
        String template,
        String icon,
        boolean notable,
        long version,
        Instant updatedAt
) {
}
