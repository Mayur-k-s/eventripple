package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TemplateRenderer {

    public static final String MISSING = "\u2014";
    public static final int MAX_RENDERED_LENGTH = 1000;

    private static final Locale INDIA_LOCALE = Locale.of("en", "IN");
    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile("\\{\\{\\s*([^}|]+?)\\s*(?:\\|\\s*([^:}]+?)\\s*(?::\\s*([^}]+?)\\s*)?)?}}");

    private final ObjectMapper objectMapper;

    public TemplateRenderer() {
        this.objectMapper = JsonMapper.builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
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
            String formatter = matcher.group(2) != null ? matcher.group(2).trim() : null;
            String formatterArg = matcher.group(3) != null ? matcher.group(3).trim() : null;

            Object raw = resolvePath(path, event, data);
            String replacement = formatValue(raw, formatter, formatterArg, event, data);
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

    private Object resolvePath(String path, ActivityEvent event, JsonNode data) {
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

    private String formatValue(
            Object raw,
            String formatter,
            String formatterArg,
            ActivityEvent event,
            JsonNode data
    ) {
        if (raw == null) {
            return MISSING;
        }
        if (raw instanceof String s && s.isBlank()) {
            return MISSING;
        }
        if (formatter == null) {
            return raw.toString();
        }
        return switch (formatter) {
            case "title" -> toTitleCase(raw.toString());
            case "money" -> formatMoney(raw, formatterArg, event, data);
            default -> raw.toString();
        };
    }

    private String toTitleCase(String input) {
        StringBuilder result = new StringBuilder(input.length());
        boolean nextUpper = true;
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (Character.isWhitespace(ch)) {
                nextUpper = true;
                result.append(ch);
            } else if (nextUpper) {
                result.append(Character.toTitleCase(ch));
                nextUpper = false;
            } else {
                result.append(Character.toLowerCase(ch));
            }
        }
        return result.toString();
    }

    private String formatMoney(Object raw, String currencyPath, ActivityEvent event, JsonNode data) {
        BigDecimal amount;
        try {
            amount = raw instanceof BigDecimal bd ? bd : new BigDecimal(raw.toString());
        } catch (NumberFormatException ex) {
            return raw.toString();
        }

        String currencyCode = null;
        if (currencyPath != null && !currencyPath.isBlank()) {
            Object resolvedCurrency = resolvePath(currencyPath, event, data);
            if (resolvedCurrency != null) {
                currencyCode = resolvedCurrency.toString().trim().toUpperCase(Locale.ROOT);
            }
        }

        boolean isWhole = amount.stripTrailingZeros().scale() <= 0;
        NumberFormat nf;
        if (currencyCode == null || currencyCode.isBlank()) {
            nf = NumberFormat.getNumberInstance(INDIA_LOCALE);
        } else {
            nf = NumberFormat.getCurrencyInstance(INDIA_LOCALE);
            try {
                nf.setCurrency(Currency.getInstance(currencyCode));
            } catch (IllegalArgumentException ignored) {
                nf = NumberFormat.getNumberInstance(INDIA_LOCALE);
            }
        }

        nf.setMinimumFractionDigits(isWhole ? 0 : 2);
        nf.setMaximumFractionDigits(Math.max(2, amount.stripTrailingZeros().scale()));
        return nf.format(amount);
    }

    private String valueOrMissing(String value) {
        return value == null || value.isBlank() ? MISSING : value;
    }
}
