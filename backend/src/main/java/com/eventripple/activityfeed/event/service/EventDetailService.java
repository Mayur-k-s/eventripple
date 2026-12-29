package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.dto.EventDetailResponse;
import com.eventripple.activityfeed.event.dto.EventDetailResponse.NotificationSummary;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import com.eventripple.activityfeed.notify.repository.NotificationDeliveryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class EventDetailService {

    private final ActivityEventRepository activityEventRepository;
    private final NotificationDeliveryRepository notificationDeliveryRepository;
    private final JsonMapper jsonMapper;

    public EventDetailService(
            ActivityEventRepository activityEventRepository,
            NotificationDeliveryRepository notificationDeliveryRepository,
            JsonMapper jsonMapper
    ) {
        this.activityEventRepository = activityEventRepository;
        this.notificationDeliveryRepository = notificationDeliveryRepository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional(readOnly = true)
    public EventDetailResponse getById(Long id, boolean includeSensitiveFields) {
        ActivityEvent event = activityEventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + id));

        JsonNode data = null;
        String failureReason = null;
        if (includeSensitiveFields) {
            failureReason = event.getFailureReason();
            if (event.getData() != null && !event.getData().isBlank()) {
                data = jsonMapper.readTree(event.getData());
            }
        }

        NotificationSummary notification = notificationDeliveryRepository.findByEventId(id)
                .map(delivery -> toSummary(delivery, includeSensitiveFields))
                .orElse(null);

        return new EventDetailResponse(
                event.getId(),
                event.getSource(),
                event.getExternalId(),
                event.getType(),
                event.getActor(),
                event.getActorId(),
                event.getSubject(),
                event.getOccurredAt(),
                event.getReceivedAt(),
                event.getStatus(),
                event.getAttempts(),
                failureReason,
                data,
                notification
        );
    }

    private NotificationSummary toSummary(NotificationDelivery delivery, boolean includeSensitiveFields) {
        return new NotificationSummary(
                delivery.getStatus(),
                delivery.getAttempts(),
                delivery.getNextAttemptAt(),
                delivery.getSentAt(),
                includeSensitiveFields ? delivery.getLastError() : null
        );
    }
}
