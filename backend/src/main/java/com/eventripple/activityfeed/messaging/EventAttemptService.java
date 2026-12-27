package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventAttemptService {

    private static final int MAX_FAILURE_REASON_LENGTH = 1000;

    private final ActivityEventRepository activityEventRepository;
    private final FailedEventService failedEventService;
    private final MessagingProperties properties;

    public EventAttemptService(
            ActivityEventRepository activityEventRepository,
            FailedEventService failedEventService,
            MessagingProperties properties
    ) {
        this.activityEventRepository = activityEventRepository;
        this.failedEventService = failedEventService;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AttemptOutcome recordFailure(long eventId, Throwable error) {
        ActivityEvent event = activityEventRepository.findByIdForUpdate(eventId)
                .orElse(null);
        if (event == null) {
            return new AttemptOutcome(0, false, true);
        }
        if (event.getStatus() == EventStatus.PROCESSED || event.getStatus() == EventStatus.FAILED) {
            return new AttemptOutcome(event.getAttempts(), event.getStatus() == EventStatus.FAILED, true);
        }

        int attempts = event.incrementAttempts();
        if (attempts >= properties.getMaxAttempts()) {
            String reason = sanitizeReason(error);
            event.markFailed(reason);
            failedEventService.recordForEvent(event, reason);
            return new AttemptOutcome(attempts, true, false);
        }
        return new AttemptOutcome(attempts, false, false);
    }

    private String sanitizeReason(Throwable error) {
        String className = error.getClass().getSimpleName();
        String message = error.getMessage();
        String combined = (message == null || message.isBlank())
                ? className
                : className + ": " + message;
        return TemplateRenderer.truncate(combined, MAX_FAILURE_REASON_LENGTH);
    }

    public record AttemptOutcome(int attempts, boolean markedFailed, boolean alreadyTerminal) {
    }
}
