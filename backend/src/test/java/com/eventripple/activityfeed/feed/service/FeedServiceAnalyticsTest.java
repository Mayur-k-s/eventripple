package com.eventripple.activityfeed.feed.service;

import com.eventripple.activityfeed.feed.dto.FeedAnalyticsBucket;
import com.eventripple.activityfeed.feed.dto.FeedAnalyticsResponse;
import com.eventripple.activityfeed.feed.repository.FeedQueryRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FeedServiceAnalyticsTest {

    private final FeedQueryRepository repository = mock(FeedQueryRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-28T10:35:12Z"), ZoneOffset.UTC);
    private final FeedService service = new FeedService(repository, clock);

    @Test
    void aggregatesHourlyBucketsAndRejectsInvalidWindows() {
        Instant expectedTo = Instant.parse("2026-12-28T11:00:00Z");
        Instant expectedFrom = Instant.parse("2026-12-27T11:00:00Z");
        List<FeedAnalyticsBucket> buckets = List.of(
                new FeedAnalyticsBucket(Instant.parse("2026-12-28T09:00:00Z"), "billing", 3),
                new FeedAnalyticsBucket(Instant.parse("2026-12-28T10:00:00Z"), "crm", 5)
        );
        when(repository.findHourlyAnalytics(expectedFrom, expectedTo)).thenReturn(buckets);

        FeedAnalyticsResponse res = service.getAnalytics(24);
        assertThat(res.hours()).isEqualTo(24);
        assertThat(res.from()).isEqualTo(expectedFrom);
        assertThat(res.to()).isEqualTo(expectedTo);
        assertThat(res.total()).isEqualTo(8);
        assertThat(res.buckets()).hasSize(2);

        assertThatThrownBy(() -> service.getAnalytics(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAnalytics(169)).isInstanceOf(IllegalArgumentException.class);
    }
}
