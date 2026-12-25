package com.eventripple.activityfeed.event.dto;

import com.eventripple.activityfeed.event.entity.EventStatus;

public record EventAcceptedResponse(Long eventId, EventStatus status) {
}
