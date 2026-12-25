package com.eventripple.activityfeed.event.mapper;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class EventMapper {

    public ActivityEvent toEntity(
            EventRequest request,
            String externalId,
            Instant occurredAtUtcMillis,
            String canonicalDataJson,
            Instant receivedAtUtcMillis
    ) {
        return new ActivityEvent(
                request.source(),
                externalId,
                request.type(),
                request.actor(),
                request.actorId(),
                request.subject(),
                occurredAtUtcMillis,
                canonicalDataJson,
                receivedAtUtcMillis
        );
    }

    public EventAcceptedResponse toAcceptedResponse(ActivityEvent event) {
        return new EventAcceptedResponse(event.getId(), event.getStatus());
    }
}
