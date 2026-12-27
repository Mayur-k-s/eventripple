package com.eventripple.activityfeed.notify.dto;

import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import java.time.Instant;

public record NotificationResponse(
        Long id,
        Long eventId,
        String eventSource,
        String eventType,
        String message,
        NotificationStatus status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant sentAt
) {
}
