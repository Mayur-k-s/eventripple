package com.eventripple.producer.client;

import com.eventripple.producer.config.ProducerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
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

@Component
@EnableConfigurationProperties(ProducerProperties.class)
public class AggregatorClient {

    private final RestClient restClient;
    private final String aggregatorUrl;
    private final String serviceToken;
    private final Clock clock;

    public AggregatorClient(ProducerProperties properties, Clock clock) {
        this.aggregatorUrl = properties.getAggregatorUrl().replaceAll("/+$", "");
        this.serviceToken = properties.getServiceToken();
        this.clock = clock;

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
                return new PermanentFailure(status, "Aggregator rejected event with HTTP " + status);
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
            return new Retryable(0, "Network error (" + cause + ")", null);
        }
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