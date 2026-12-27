package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.config.SlackProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "eventripple.notify.mode", havingValue = "slack")
public class SlackWebhookNotifier implements FeedNotifier {

    private final RestClient restClient;
    private final String webhookUrl;
    private final Clock clock;

    public SlackWebhookNotifier(SlackProperties properties, Clock clock) {
        this.webhookUrl = properties.getWebhookUrl();
        this.clock = clock;
        if (this.webhookUrl == null || this.webhookUrl.isBlank()) {
            throw new IllegalStateException("SLACK_WEBHOOK_URL must be set when eventripple.notify.mode=slack");
        }
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public void send(String message) {
        ResponseEntity<Void> response;
        String escapedMessage = SlackTextEscaper.escape(message);
        try {
            response = restClient.post()
                    .uri(webhookUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", escapedMessage))
                    .retrieve()
                    .onStatus(status -> true, (req, res) -> {
                        // Inspect status code below without throwing RestClientResponseException containing body/URL.
                    })
                    .toBodilessEntity();
        } catch (Exception ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            throw new NotificationSendException("Slack request failed: " + cause.getClass().getSimpleName());
        }

        int code = response.getStatusCode().value();
        if (code >= 200 && code < 300) {
            return;
        }
        if (code == 429) {
            String retryAfter = response.getHeaders().getFirst("Retry-After");
            Long seconds = parseRetryAfterSeconds(retryAfter, clock.instant());
            throw new NotificationSendException("Slack rate limited (HTTP 429)", seconds);
        }
        throw new NotificationSendException("Slack returned HTTP " + code);
    }

    public static Long parseRetryAfterSeconds(String header, Instant now) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String trimmed = header.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            return Math.max(1L, seconds);
        } catch (NumberFormatException ignored) {
            // Try HTTP-date format below.
        }
        try {
            Instant target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            long diff = Duration.between(now, target).getSeconds();
            return Math.max(1L, diff);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
