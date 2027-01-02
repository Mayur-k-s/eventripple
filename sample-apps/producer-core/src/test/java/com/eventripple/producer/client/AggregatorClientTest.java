package com.eventripple.producer.client;

import com.eventripple.producer.client.AggregatorClient.PermanentFailure;
import com.eventripple.producer.client.AggregatorClient.Retryable;
import com.eventripple.producer.client.AggregatorClient.Sent;
import com.eventripple.producer.config.ProducerProperties;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class AggregatorClientTest {

    static WireMockServer wireMock;
    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-28T10:00:00Z"), ZoneOffset.UTC);
    private AggregatorClient client;

    @BeforeAll
    static void startServer() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopServer() {
        wireMock.stop();
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        ProducerProperties props = new ProducerProperties();
        props.setSource("billing");
        props.setAggregatorUrl(wireMock.baseUrl() + "///");
        props.setServiceToken("test-token");
        client = new AggregatorClient(props, FIXED_CLOCK, JsonMapper.builder().build());
    }

    @Test
    void returnsRetryable401WhenServiceTokenIsMissing() {
        ProducerProperties props = new ProducerProperties();
        props.setSource("billing");
        props.setAggregatorUrl(wireMock.baseUrl());
        props.setServiceToken("   ");
        AggregatorClient unconfigured = new AggregatorClient(props, FIXED_CLOCK, JsonMapper.builder().build());

        assertThat(unconfigured.postEvent("{}")).isEqualTo(new Retryable(401, "SERVICE_TOKEN is not configured", null));
    }

    @Test
    void handles2xxAsSentAndMaps401_429_5xxAndNetworkFailure() {
        wireMock.stubFor(post(urlEqualTo("/api/events")).willReturn(aResponse().withStatus(202)));
        assertThat(client.postEvent("{}")).isEqualTo(new Sent(202));

        wireMock.stubFor(post(urlEqualTo("/api/events")).willReturn(aResponse().withStatus(401)));
        Retryable unauth = (Retryable) client.postEvent("{}");
        assertThat(unauth.status()).isEqualTo(401);

        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "15")));
        Retryable limited = (Retryable) client.postEvent("{}");
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.retryAfterSeconds()).isEqualTo(15L);

        wireMock.stubFor(post(urlEqualTo("/api/events")).willReturn(aResponse().withStatus(503)));
        Retryable unavailable = (Retryable) client.postEvent("{}");
        assertThat(unavailable.status()).isEqualTo(503);

        ProducerProperties badProps = new ProducerProperties();
        badProps.setSource("billing");
        badProps.setAggregatorUrl("http://127.0.0.1:1");
        badProps.setServiceToken("test-token");
        badProps.setConnectTimeoutMs(200);
        badProps.setReadTimeoutMs(200);
        AggregatorClient broken = new AggregatorClient(badProps, FIXED_CLOCK, JsonMapper.builder().build());
        Retryable net = (Retryable) broken.postEvent("{}");
        assertThat(net.status()).isZero();
        assertThat(net.reason()).startsWith("Network error (");
    }

    @Test
    void extractsFieldErrorsAndMessageFrom400Response() {
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "timestamp": "2026-12-28T10:00:00Z",
                                  "status": 400,
                                  "code": "VALIDATION_ERROR",
                                  "message": "Validation failed",
                                  "fieldErrors": [
                                    { "field": "type", "message": "must be lowercase dotted" }
                                  ]
                                }
                                """)));

        AggregatorClient.SendOutcome outcome = client.postEvent("{}");
        assertThat(outcome).isInstanceOf(PermanentFailure.class);
        assertThat(((PermanentFailure) outcome).reason())
                .isEqualTo("HTTP 400: type must be lowercase dotted");
    }

    @Test
    void extractsMessageWhenFieldErrorsEmptyAndFallsBackOnInvalidOrBlankBody() {
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "timestamp": "2026-12-28T10:00:00Z",
                                  "status": 400,
                                  "code": "VALIDATION_ERROR",
                                  "message": "occurredAt must not be more than 5 minutes in the future",
                                  "fieldErrors": []
                                }
                                """)));

        assertThat(((PermanentFailure) client.postEvent("{}")).reason())
                .isEqualTo("HTTP 400: occurredAt must not be more than 5 minutes in the future");

        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(403).withBody("not json")));
        assertThat(((PermanentFailure) client.postEvent("{}")).reason())
                .isEqualTo("Aggregator rejected event with HTTP 403");

        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(413).withBody("")));
        assertThat(((PermanentFailure) client.postEvent("{}")).reason())
                .isEqualTo("Aggregator rejected event with HTTP 413");

        assertThat(client.extractFailureReason(400, "null")).isEqualTo("Aggregator rejected event with HTTP 400");
        assertThat(client.extractFailureReason(400, "{\"message\":\"   \"}"))
                .isEqualTo("Aggregator rejected event with HTTP 400");
    }

    @Test
    void parsesRetryAfterInNumericAndHttpDateFormats() {
        assertThat(client.parseRetryAfterSeconds(null)).isNull();
        assertThat(client.parseRetryAfterSeconds("  ")).isNull();
        assertThat(client.parseRetryAfterSeconds("0")).isNull();
        assertThat(client.parseRetryAfterSeconds("42")).isEqualTo(42L);
        assertThat(client.parseRetryAfterSeconds("not-a-date")).isNull();

        String futureDate = ZonedDateTime.ofInstant(FIXED_CLOCK.instant().plusSeconds(30), ZoneOffset.UTC)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME);
        String pastDate = ZonedDateTime.ofInstant(FIXED_CLOCK.instant().minusSeconds(10), ZoneOffset.UTC)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME);
        assertThat(client.parseRetryAfterSeconds(futureDate)).isEqualTo(30L);
        assertThat(client.parseRetryAfterSeconds(pastDate)).isNull();
    }
}
