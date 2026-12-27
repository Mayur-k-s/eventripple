package com.eventripple.activityfeed.failedevent.dto;

import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import io.swagger.v3.oas.annotations.media.Schema;

public record ReplayFailedEventResponse(
        @Schema(example = "7") Long id,
        @Schema(example = "42") Long eventId,
        @Schema(example = "REPLAYED") FailedEventStatus status
) {
}
