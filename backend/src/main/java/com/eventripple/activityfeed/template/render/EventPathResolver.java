package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class EventPathResolver {

    public Object resolvePath(String path, ActivityEvent event, JsonNode data) {
        return switch (path) {
            case "actor" -> event.getActor();
            case "actorId" -> event.getActorId();
            case "subject" -> event.getSubject();
            case "source" -> event.getSource();
            case "type" -> event.getType();
            case "occurredAt" -> event.getOccurredAt() != null ? event.getOccurredAt().toString() : null;
            default -> {
                if (path.startsWith("data.")) {
                    yield resolveDataPath(data, path.substring(5));
                }
                yield null;
            }
        };
    }

    private Object resolveDataPath(JsonNode data, String subPath) {
        if (data == null || data.isNull()) {
            return null;
        }
        JsonNode current = data;
        for (String segment : subPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        if (current == null || current.isNull() || current.isMissingNode()) {
            return null;
        }
        if (current.isNumber()) {
            return current.decimalValue();
        }
        if (current.isString()) {
            return current.asString();
        }
        if (current.isBoolean()) {
            return current.asBoolean();
        }
        return current.toString();
    }
}
