package com.eventripple.activityfeed.feed.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedFilterTest {

    @Test
    void rejectsBothActorIdAndActorTogether() {
        assertThatThrownBy(() -> FeedFilter.fromParams(null, null, "u-1", "Asha", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("actorId or actor");
    }

    @Test
    void rejectsFromAtOrAfterToAndMissingOffset() {
        assertThatThrownBy(() -> FeedFilter.fromParams(
                null, null, null, null, "2026-12-25T10:00:00Z", "2026-12-25T10:00:00Z"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");

        assertThatThrownBy(() -> FeedFilter.fromParams(
                null, null, null, null, "2026-12-25T10:00:00", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("offset");
    }

    @Test
    void normalizesBlanksAndConvertsOffsetToUtc() {
        FeedFilter filter = FeedFilter.fromParams(
                "  ",
                "billing",
                "u-1",
                " ",
                "2026-12-25T15:30:00.000+05:30",
                "2026-12-26T00:00:00.000Z"
        );
        assertThat(filter.type()).isNull();
        assertThat(filter.source()).isEqualTo("billing");
        assertThat(filter.actorId()).isEqualTo("u-1");
        assertThat(filter.actor()).isNull();
        assertThat(filter.from()).isEqualTo(Instant.parse("2026-12-25T10:00:00.000Z"));
        assertThat(filter.to()).isEqualTo(Instant.parse("2026-12-26T00:00:00.000Z"));
    }
}
