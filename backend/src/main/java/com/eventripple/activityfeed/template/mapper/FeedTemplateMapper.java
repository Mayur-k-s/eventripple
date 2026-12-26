package com.eventripple.activityfeed.template.mapper;

import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.springframework.stereotype.Component;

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
}
