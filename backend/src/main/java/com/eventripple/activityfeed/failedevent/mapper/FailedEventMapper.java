package com.eventripple.activityfeed.failedevent.mapper;

import com.eventripple.activityfeed.failedevent.dto.FailedEventResponse;
import com.eventripple.activityfeed.failedevent.dto.ReplayFailedEventResponse;
import com.eventripple.activityfeed.failedevent.entity.FailedEvent;
import org.springframework.stereotype.Component;

@Component
public class FailedEventMapper {

    public FailedEventResponse toResponse(FailedEvent entity, Integer attempts) {
        return new FailedEventResponse(
                entity.getId(),
                entity.getEventId(),
                entity.getSource(),
                entity.getExternalId(),
                entity.getReason(),
                entity.getStatus(),
                attempts,
                entity.getFailedAt(),
                entity.getReplayedAt()
        );
    }

    public ReplayFailedEventResponse toReplayResponse(FailedEvent entity) {
        return new ReplayFailedEventResponse(
                entity.getId(),
                entity.getEventId(),
                entity.getStatus()
        );
    }
}
