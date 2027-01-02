package com.eventripple.producer.client;

import com.eventripple.producer.common.ApiError;
import com.eventripple.producer.common.FieldErrorDetail;
import com.eventripple.producer.config.ProducerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.stream.Collectors;

@Component
@EnableConfigurationProperties(ProducerProperties.class)
public class AggregatorClient {

    private static final Logger log = LoggerFactory.getLogger(AggregatorClient.class);

    private final RestClient restClient;
    private final String aggregatorUrl;
    private final String serviceToken;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public AggregatorClient(ProducerProperties properties, Clock clock, ObjectMapper objectMapper) {
        this.aggregatorUrl = properties.getAggregatorUrl().replaceAll("/+$", "");
        this.serviceToken = properties.getServiceToken();
        this.clock = clock;
        this.objectMapper = objectMapper;

        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));

        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    public SendOutcome postEvent(String payloadJson) {
        if (serviceToken == null || serviceToken.isBlank()) {
            return new Retryable(401, "SERVICE_TOKEN is not configured", null);
        }
        try {
            ResponseEntity<String> response = restClient.post()
                    .uri(aggregatorUrl + "/api/events")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + serviceToken)
                    .body(payloadJson)
                    .retrieve()
                    .onStatus(status -> true, (req, res) -> {
                        // Inspect status code directly below without throwing RestClientResponseException.
                    })
                    .toEntity(String.class);

            int status = response.getStatusCode().value();
            if (status >= 200 && status < 300) {
                return new Sent(status);
            }
            if (status == 400 || status == 403 || status == 413) {
                return new PermanentFailure(status, extractFailureReason(status, response.getBody()));
            }
            if (status == 401) {
                return new Retryable(401, "HTTP 401 Unauthorized (token may be expired or invalid)", null);
            }
            if (status == 429) {
                Long retryAfter = parseRetryAfterSeconds(response.getHeaders().getFirst("Retry-After"));
                return new Retryable(429, "HTTP 429 Too Many Requests", retryAfter);
            }
            // 5xx and any other unexpected status stay retryable.
            return new Retryable(status, "Unexpected HTTP " + status + " from aggregator", null);
        } catch (Exception ex) {
            String cause = ex.getCause() != null ? ex.getCause().getClass().getSimpleName() : ex.getClass().getSimpleName();
            log.warn("Failed to deliver event to aggregator (cause={})", cause);
            return new Retryable(0, "Network error (" + cause + ")", null);
        }
    }

    String extractFailureReason(int status, String body) {
        String fallback = "Aggregator rejected event with HTTP " + status;
        if (body == null || body.isBlank()) {
            return fallback;
        }
        try {
            ApiError error = objectMapper.readValue(body, ApiError.class);
            if (error == null) {
                return fallback;
            }
            String fields = "";
            if (error.fieldErrors() != null && !error.fieldErrors().isEmpty()) {
                fields = error.fieldErrors().stream()
                        .map(this::formatFieldError)
                        .collect(Collectors.joining("; "));
            }
            if (!fields.isEmpty()) {
                return "HTTP " + status + ": " + fields;
            }
            if (error.message() != null && !error.message().isBlank()) {
                return "HTTP " + status + ": " + error.message().trim();
            }
            return fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private String formatFieldError(FieldErrorDetail detail) {
        return detail.field() + " " + detail.message();
    }

    Long parseRetryAfterSeconds(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String trimmed = header.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            return seconds > 0 ? seconds : null;
        } catch (NumberFormatException ignored) {
            // Try HTTP-date format.
        }
        try {
            Instant retryAt = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            long seconds = Duration.between(Instant.now(clock), retryAt).getSeconds();
            return seconds > 0 ? seconds : null;
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    public sealed interface SendOutcome permits Sent, Retryable, PermanentFailure {
    }

    public record Sent(int status) implements SendOutcome {
    }

    public record Retryable(int status, String reason, Long retryAfterSeconds) implements SendOutcome {
    }

    public record PermanentFailure(int status, String reason) implements SendOutcome {
    }
}
