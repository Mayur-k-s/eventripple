package com.eventripple.activityfeed.notify;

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
