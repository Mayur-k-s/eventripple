package com.eventripple.activityfeed.template.mapper;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

@Component
public class FeedTemplateMapper {

    public FeedTemplateResponse toResponse(FeedTemplate template) {
        return new FeedTemplateResponse(
                template.getId(),
                template.getEventType(),
                template.getTemplate(),
                template.getIcon(),
                template.isNotable(),
                template.getVersion(),
                template.getUpdatedAt()
        );
    }

    public ActivityEvent toSampleEvent(TemplatePreviewRequest request, FeedTemplate template, Instant now) {
        Instant occurredAt = (request.occurredAt() != null && !request.occurredAt().isBlank())
                ? OffsetDateTime.parse(request.occurredAt()).toInstant().truncatedTo(ChronoUnit.MILLIS)
                : now;
        String dataJson = (request.data() != null && !request.data().isNull())
                ? request.data().toString()
                : null;
        return new ActivityEvent(
                request.source(),
                "preview",
                request.type() != null ? request.type() : template.getEventType(),
                request.actor(),
                request.actorId(),
                request.subject(),
                occurredAt,
                dataJson,
                now
        );
    }
}
