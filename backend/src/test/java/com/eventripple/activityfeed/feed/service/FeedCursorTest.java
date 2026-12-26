package com.eventripple.activityfeed.feed.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedCursorTest {

    @Test
    void roundTripsOccurredAtAndId() {
        FeedCursor original = new FeedCursor(Instant.parse("2026-12-25T10:00:00.123Z"), 42L);
        String encoded = original.encode();
        FeedCursor decoded = FeedCursor.decode(encoded);

        assertThat(decoded).isEqualTo(original);
    }

    @Test
    void rejectsMalformedCursors() {
        for (String bad : new String[]{"", "   ", "not-base64!", "YWJj", "MTIzOjA=", "MTIzOmFiYw==", "LTE6MQ=="}) {
            assertThatThrownBy(() -> FeedCursor.decode(bad))
                    .as("cursor=%s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
