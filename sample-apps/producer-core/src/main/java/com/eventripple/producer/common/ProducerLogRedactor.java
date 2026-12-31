package com.eventripple.producer.common;

import java.util.regex.Pattern;

/**
 * Redacts credentials, tokens, JWTs, and Slack webhook URLs before log output.
 */
public final class ProducerLogRedactor {

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-~+/]+=*");
    private static final Pattern JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}");
    private static final Pattern SLACK_WEBHOOK_PATTERN =
            Pattern.compile("https://hooks\\.slack\\.com/services/\\S+");
    private static final Pattern KEY_VALUE_PATTERN =
            Pattern.compile("(?i)((?:password|secret|token|webhook[_-]?url|authorization)\\s*[=:]\\s*\"?)[^\\s,;)}\"]+");

    private ProducerLogRedactor() {
    }

    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = BEARER_PATTERN.matcher(text).replaceAll("$1[REDACTED]");
        result = JWT_PATTERN.matcher(result).replaceAll("[REDACTED_JWT]");
        result = SLACK_WEBHOOK_PATTERN.matcher(result).replaceAll("https://hooks.slack.com/services/[REDACTED]");
        result = KEY_VALUE_PATTERN.matcher(result).replaceAll("$1[REDACTED]");
        return result;
    }
}
