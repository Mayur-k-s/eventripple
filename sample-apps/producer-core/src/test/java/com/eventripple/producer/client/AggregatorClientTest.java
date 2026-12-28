package com.eventripple.producer.client;

import com.eventripple.producer.client.AggregatorClient.PermanentFailure;
import com.eventripple.producer.config.ProducerProperties;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class AggregatorClientTest {

    static WireMockServer wireMock;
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
        props.setAggregatorUrl(wireMock.baseUrl());
        props.setServiceToken("test-token");
        client = new AggregatorClient(props, Clock.systemUTC(), JsonMapper.builder().build());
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
    void extractsMessageWhenFieldErrorsEmptyAndFallsBackOnInvalidBody() {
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
    }
}
