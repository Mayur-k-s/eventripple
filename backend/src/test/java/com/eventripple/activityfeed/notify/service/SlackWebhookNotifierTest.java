package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.config.SlackProperties;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SlackWebhookNotifierTest {

    @Test
    void parsesDeltaSecondsAndHttpDateRetryAfter() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");

        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("42", now)).isEqualTo(42L);
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("0", now)).isEqualTo(1L);
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("-5", now)).isEqualTo(1L);

        String httpDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(90).atOffset(ZoneOffset.UTC));
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds(httpDate, now)).isEqualTo(90L);
        String pastDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.minusSeconds(10).atOffset(ZoneOffset.UTC));
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds(pastDate, now)).isEqualTo(1L);

        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds(null, now)).isNull();
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("   ", now)).isNull();
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("invalid", now)).isNull();
    }

    @Test
    void rejectsBlankWebhookUrlAndHandles200And429And500AndFault() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-26T10:00:00Z"), ZoneOffset.UTC);
        SlackProperties blankProps = new SlackProperties();
        assertThatThrownBy(() -> new SlackWebhookNotifier(blankProps, clock))
                .isInstanceOf(IllegalStateException.class);
        blankProps.setWebhookUrl("   ");
        assertThatThrownBy(() -> new SlackWebhookNotifier(blankProps, clock))
                .isInstanceOf(IllegalStateException.class);

        WireMockServer wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
        try {
            SlackProperties props = new SlackProperties();
            props.setWebhookUrl(wireMock.baseUrl() + "/hook");
            props.setConnectTimeoutMs(1000);
            props.setReadTimeoutMs(1000);
            SlackWebhookNotifier notifier = new SlackWebhookNotifier(props, clock);

            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withStatus(200)));
            assertThatCode(() -> notifier.send("hello <world> & team")).doesNotThrowAnyException();

            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withStatus(299)));
            assertThatCode(() -> notifier.send("boundary-299")).doesNotThrowAnyException();

            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withStatus(300)));
            assertThatThrownBy(() -> notifier.send("boundary-300"))
                    .isInstanceOf(NotificationSendException.class)
                    .hasMessageContaining("300");

            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "15")));
            assertThatThrownBy(() -> notifier.send("rate"))
                    .isInstanceOf(NotificationSendException.class)
                    .hasMessageContaining("429")
                    .extracting("retryAfterSeconds").isEqualTo(15L);

            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withStatus(500)));
            assertThatThrownBy(() -> notifier.send("err"))
                    .isInstanceOf(NotificationSendException.class)
                    .hasMessageContaining("500");

            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/hook")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
            assertThatThrownBy(() -> notifier.send("net"))
                    .isInstanceOf(NotificationSendException.class)
                    .hasMessageContaining("Slack request failed");
        } finally {
            wireMock.stop();
        }
    }
}
