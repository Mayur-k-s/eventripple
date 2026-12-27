package com.eventripple.activityfeed.event.dto;

import com.eventripple.activityfeed.event.entity.EventStatus;
import io.swagger.v3.oas.annotations.media.Schema;

public record EventAcceptedResponse(
        @Schema(example = "42") Long eventId,
        @Schema(example = "RECEIVED") EventStatus status
) {
}
