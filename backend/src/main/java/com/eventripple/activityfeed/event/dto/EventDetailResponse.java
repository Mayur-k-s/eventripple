package com.eventripple.activityfeed.event.dto;

import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;

public record EventDetailResponse(
        Long id,
        String source,
        String externalId,
        String type,
        String actor,
        String actorId,
        String subject,
        Instant occurredAt,
        Instant receivedAt,
        EventStatus status,
        int attempts,
        String failureReason,
        JsonNode data,
        NotificationSummary notification
) {
    public record NotificationSummary(
            NotificationStatus status,
            int attempts,
            Instant nextAttemptAt,
            Instant sentAt,
            String lastError
    ) {
    }
}
