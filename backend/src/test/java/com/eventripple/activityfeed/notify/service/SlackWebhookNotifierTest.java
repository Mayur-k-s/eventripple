package com.eventripple.activityfeed.notify.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;

class SlackWebhookNotifierTest {

    @Test
    void parsesDeltaSecondsAndHttpDateRetryAfter() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");

        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("42", now)).isEqualTo(42L);
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("0", now)).isEqualTo(1L);

        String httpDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(90).atOffset(ZoneOffset.UTC));
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds(httpDate, now)).isEqualTo(90L);

        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds(null, now)).isNull();
        assertThat(SlackWebhookNotifier.parseRetryAfterSeconds("invalid", now)).isNull();
    }
}
