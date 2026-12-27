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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TemplateRenderer {

    public static final String MISSING = "\u2014";
    public static final int MAX_RENDERED_LENGTH = 1000;

    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile("\\{\\{\\s*([^}|]+?)\\s*(?:\\|\\s*([^:}]+?)\\s*(?::\\s*([^}]+?)\\s*)?)?}}");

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
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(templateString);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(1).trim();
            String formatterName = matcher.group(2) != null ? matcher.group(2).trim() : null;
            String formatterArg = matcher.group(3) != null ? matcher.group(3).trim() : null;

            Object raw = pathResolver.resolvePath(path, event, data);
            String replacement = formatValue(raw, formatterName, formatterArg, event, data);
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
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
