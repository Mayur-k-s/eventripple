package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import tools.jackson.databind.JsonNode;

public interface TemplateValueFormatter {

    String name();

    String format(Object raw, String arg, ActivityEvent event, JsonNode data, EventPathResolver resolver);
}
