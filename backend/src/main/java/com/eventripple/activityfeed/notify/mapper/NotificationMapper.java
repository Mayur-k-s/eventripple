package com.eventripple.activityfeed.notify.mapper;

import com.eventripple.activityfeed.notify.dto.NotificationResponse;
import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import org.springframework.stereotype.Component;

@Component
public class NotificationMapper {

    public NotificationResponse toResponse(NotificationDelivery entity) {
        return new NotificationResponse(
                entity.getId(),
                entity.getEvent().getId(),
                entity.getEvent().getSource(),
                entity.getEvent().getType(),
                entity.getMessage(),
                entity.getStatus(),
                entity.getAttempts(),
                entity.getNextAttemptAt(),
                entity.getLastError(),
                entity.getSentAt()
        );
    }
}
