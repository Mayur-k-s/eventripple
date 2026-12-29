package com.eventripple.activityfeed.failedevent.dto;

import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Response DTO for listing failed events. Intentionally omits {@code payload}.
 */
public record FailedEventResponse(
        @Schema(example = "7") Long id,
        @Schema(example = "42") Long eventId,
        @Schema(example = "billing") String source,
        @Schema(example = "evt-inv-104") String externalId,
        @Schema(example = "IllegalStateException: Temporary failure") String reason,
        @Schema(example = "FAILED") FailedEventStatus status,
        @Schema(example = "4", nullable = true, description = "Processing attempts from activity_event; null for broken messages") Integer attempts,
        @Schema(example = "2026-12-27T10:00:00Z") Instant failedAt,
        @Schema(nullable = true) Instant replayedAt
) {
}
