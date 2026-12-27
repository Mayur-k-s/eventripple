package com.eventripple.activityfeed.feed.service;

import com.eventripple.activityfeed.feed.dto.FeedCursor;
import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedFilter;
import com.eventripple.activityfeed.feed.dto.FeedItemResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.repository.FeedQueryRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FeedServiceTest {

    private final Instant now = Instant.parse("2026-12-27T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void getFeedReturnsCursorAndWatermarkWhenMoreRowsExist() {
        FeedQueryRepository repo = mock(FeedQueryRepository.class);
        FeedItemResponse r1 = item(10L, "2026-12-27T11:59:00Z");
        FeedItemResponse r2 = item(9L, "2026-12-27T11:58:00Z");
        when(repo.currentWatermark(now.minusSeconds(5))).thenReturn(99L);
        when(repo.findFeedPage(any(FeedFilter.class), eq(null), eq(2))).thenReturn(List.of(r1, r2));

        FeedService service = new FeedService(repo, clock);
        FeedPageResponse page = service.getFeed(null, null, null, null, null, null, null, 1);

        assertThat(page.items()).containsExactly(r1);
        assertThat(page.watermark()).isEqualTo(99L);
        assertThat(page.nextCursor()).isEqualTo(new FeedCursor(r1.occurredAt(), 10L).encode());
    }

    @Test
    void getFeedDecodesCursorAndOmitsNextCursorOnLastPage() {
        FeedQueryRepository repo = mock(FeedQueryRepository.class);
        FeedCursor cursor = new FeedCursor(Instant.parse("2026-12-27T11:59:00Z"), 10L);
        FeedItemResponse r1 = item(9L, "2026-12-27T11:58:00Z");
        when(repo.currentWatermark(any())).thenReturn(50L);
        when(repo.findFeedPage(any(FeedFilter.class), eq(cursor), eq(3))).thenReturn(List.of(r1));

        FeedService service = new FeedService(repo, clock);
        FeedPageResponse page = service.getFeed(null, null, null, null, null, null, cursor.encode(), 2);

        assertThat(page.items()).containsExactly(r1);
        assertThat(page.nextCursor()).isNull();

        when(repo.findFeedPage(any(FeedFilter.class), eq(null), eq(2))).thenReturn(List.of(r1));
        FeedPageResponse exactFit = service.getFeed(null, null, null, null, null, null, null, 1);
        assertThat(exactFit.items()).containsExactly(r1);
        assertThat(exactFit.nextCursor()).isNull();
    }

    @Test
    void getUpdatesAdvancesWatermarkWhenHasMoreAndUsesSafeWatermarkOtherwise() {
        FeedQueryRepository repo = mock(FeedQueryRepository.class);
        FeedItemResponse r1 = item(11L, "2026-12-27T11:59:59Z");
        FeedItemResponse r2 = item(12L, "2026-12-27T12:00:00Z");
        when(repo.currentWatermark(now.minusSeconds(5))).thenReturn(5L);
        when(repo.findUpdates(any(), eq(10L), eq(2))).thenReturn(List.of(r1, r2));
        when(repo.findUpdates(any(), eq(11L), eq(2))).thenReturn(List.of(r2));

        FeedService service = new FeedService(repo, clock);
        FeedUpdatesResponse first = service.getUpdates(10L, null, null, null, null, null, null, 1);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.watermark()).isEqualTo(11L);
        assertThat(first.items()).containsExactly(r1);

        FeedUpdatesResponse second = service.getUpdates(11L, null, null, null, null, null, null, 1);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.watermark()).isEqualTo(5L);
        assertThat(second.items()).containsExactly(r2);
    }

    @Test
    void validatesSinceAndLimitAndDelegatesFacets() {
        FeedQueryRepository repo = mock(FeedQueryRepository.class);
        FeedFacetsResponse facets = new FeedFacetsResponse(List.of(), List.of(), List.of());
        when(repo.findFacets()).thenReturn(facets);

        FeedService service = new FeedService(repo, clock);
        assertThat(service.getFacets()).isSameAs(facets);
        assertThatThrownBy(() -> service.getFeed(null, null, null, null, null, null, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getFeed(null, null, null, null, null, null, null, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getUpdates(-1L, null, null, null, null, null, null, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getUpdates(0L, null, null, null, null, null, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        when(repo.findUpdates(any(), anyLong(), anyInt())).thenReturn(List.of());
        assertThat(service.getUpdates(0L, null, null, null, null, null, null, 100).items()).isEmpty();
    }

    private FeedItemResponse item(long id, String occurredAt) {
        return new FeedItemResponse(id, id, Instant.parse(occurredAt), "billing", "invoice.created",
                "Asha", "u-1", "INV-" + id, "Text " + id, "File", false);
    }
}
