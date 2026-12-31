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
        when(repository.findHourlyAnalytics(expectedFrom, expectedTo, 0)).thenReturn(buckets);

        FeedAnalyticsResponse res = service.getAnalytics(24, 0);
        assertThat(res.hours()).isEqualTo(24);
        assertThat(res.from()).isEqualTo(expectedFrom);
        assertThat(res.to()).isEqualTo(expectedTo);
        assertThat(res.total()).isEqualTo(8);
        assertThat(res.buckets()).hasSize(2);

        // +330 (IST, UTC+5:30): 10:35:12Z = 16:05:12+05:30 -> next local hour 17:00+05:30 = 11:30:00Z
        Instant istTo = Instant.parse("2026-12-28T11:30:00Z");
        Instant istFrom = Instant.parse("2026-12-27T11:30:00Z");
        when(repository.findHourlyAnalytics(istFrom, istTo, 330)).thenReturn(buckets);
        FeedAnalyticsResponse istRes = service.getAnalytics(24, 330);
        assertThat(istRes.from()).isEqualTo(istFrom);
        assertThat(istRes.to()).isEqualTo(istTo);

        // -300 (EST, UTC-5): 10:35:12Z = 05:35:12-05:00 -> next local hour 06:00-05:00 = 11:00:00Z
        Instant estTo = Instant.parse("2026-12-28T11:00:00Z");
        Instant estFrom = Instant.parse("2026-12-27T11:00:00Z");
        when(repository.findHourlyAnalytics(estFrom, estTo, -300)).thenReturn(buckets);
        FeedAnalyticsResponse estRes = service.getAnalytics(24, -300);
        assertThat(estRes.from()).isEqualTo(estFrom);
        assertThat(estRes.to()).isEqualTo(estTo);

        // Boundary values (-840, 840) succeed; out-of-range values fail.
        when(repository.findHourlyAnalytics(Instant.parse("2026-12-27T11:00:00Z"), Instant.parse("2026-12-28T11:00:00Z"), 840)).thenReturn(List.of());
        when(repository.findHourlyAnalytics(Instant.parse("2026-12-27T11:00:00Z"), Instant.parse("2026-12-28T11:00:00Z"), -840)).thenReturn(List.of());
        assertThat(service.getAnalytics(24, 840).total()).isZero();
        assertThat(service.getAnalytics(24, -840).total()).isZero();

        assertThatThrownBy(() -> service.getAnalytics(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAnalytics(169, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAnalytics(24, -841)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAnalytics(24, 841)).isInstanceOf(IllegalArgumentException.class);
    }
}
