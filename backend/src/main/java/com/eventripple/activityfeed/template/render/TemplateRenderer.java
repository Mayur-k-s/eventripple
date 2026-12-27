package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class TemplateRenderer {

    public static final String MISSING = "\u2014";
    public static final int MAX_RENDERED_LENGTH = 1000;

    private final ObjectMapper objectMapper;
    private final EventPathResolver pathResolver;
    private final Map<String, TemplateValueFormatter> formatters;

    public TemplateRenderer(
            ObjectMapper objectMapper,
            EventPathResolver pathResolver,
            List<TemplateValueFormatter> formatters
    ) {
        this.objectMapper = objectMapper;
        this.pathResolver = pathResolver;
        Map<String, TemplateValueFormatter> byName = new HashMap<>();
        for (TemplateValueFormatter formatter : formatters) {
            TemplateValueFormatter previous = byName.put(formatter.name(), formatter);
            if (previous != null) {
                throw new IllegalStateException("Duplicate template formatter registered for name: " + formatter.name());
            }
        }
        this.formatters = Map.copyOf(byName);
    }

    public RenderedFeed render(ActivityEvent event, Optional<FeedTemplate> templateOpt) {
        if (templateOpt.isEmpty()) {
            String actor = valueOrMissing(event.getActor());
            String subject = valueOrMissing(event.getSubject());
            String generic = actor + " \u00b7 " + event.getType() + " \u00b7 " + subject;
            return new RenderedFeed(truncate(generic, MAX_RENDERED_LENGTH), null, false);
        }

        FeedTemplate template = templateOpt.get();
        JsonNode data = parseData(event.getData());
        String rendered = applyTemplate(template.getTemplate(), event, data);
        return new RenderedFeed(
                truncate(rendered, MAX_RENDERED_LENGTH),
                template.getIcon(),
                template.isNotable()
        );
    }

    public String applyTemplate(String templateString, ActivityEvent event, JsonNode data) {
        int len = templateString.length();
        int pos = 0;
        StringBuilder out = new StringBuilder(len);
        while (pos < len) {
            int open = templateString.indexOf("{{", pos);
            if (open < 0) {
                out.append(templateString, pos, len);
                break;
            }
            int close = templateString.indexOf("}}", open + 2);
            if (close < 0) {
                out.append(templateString, pos, len);
                break;
            }
            PlaceholderSpec spec = parsePlaceholder(templateString.substring(open + 2, close));
            if (spec == null) {
                out.append(templateString, pos, open + 1);
                pos = open + 1;
                continue;
            }
            out.append(templateString, pos, open);
            Object raw = pathResolver.resolvePath(spec.path(), event, data);
            out.append(formatValue(raw, spec.formatterName(), spec.formatterArg(), event, data));
            pos = close + 2;
        }
        return out.toString();
    }

    private PlaceholderSpec parsePlaceholder(String body) {
        if (body.indexOf('}') >= 0) {
            return null;
        }
        int pipe = body.indexOf('|');
        if (pipe < 0) {
            String path = body.trim();
            return path.isEmpty() ? null : new PlaceholderSpec(path, null, null);
        }
        String path = body.substring(0, pipe).trim();
        if (path.isEmpty()) {
            return null;
        }
        String rest = body.substring(pipe + 1);
        int colon = rest.indexOf(':');
        if (colon < 0) {
            String formatter = rest.trim();
            return formatter.isEmpty() ? null : new PlaceholderSpec(path, formatter, null);
        }
        String formatter = rest.substring(0, colon).trim();
        String arg = rest.substring(colon + 1).trim();
        if (formatter.isEmpty() || arg.isEmpty()) {
            return null;
        }
        return new PlaceholderSpec(path, formatter, arg);
    }

    private record PlaceholderSpec(String path, String formatterName, String formatterArg) {
    }

    public static String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text;
        }
        int end = maxChars;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private JsonNode parseData(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readTree(json);
    }

    private String formatValue(
            Object raw,
            String formatterName,
            String formatterArg,
            ActivityEvent event,
            JsonNode data
    ) {
        if (raw == null || (raw instanceof String s && s.isBlank())) {
            return MISSING;
        }
        if (formatterName == null) {
            return raw.toString();
        }
        TemplateValueFormatter formatter = formatters.get(formatterName);
        if (formatter == null) {
            return raw.toString();
        }
        return formatter.format(raw, formatterArg, event, data, pathResolver);
    }

    private String valueOrMissing(String value) {
        return value == null || value.isBlank() ? MISSING : value;
    }
}
