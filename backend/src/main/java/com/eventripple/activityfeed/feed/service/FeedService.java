package com.eventripple.activityfeed.feed.service;

import com.eventripple.activityfeed.feed.dto.FeedAnalyticsBucket;
import com.eventripple.activityfeed.feed.dto.FeedAnalyticsResponse;
import com.eventripple.activityfeed.feed.dto.FeedCursor;
import com.eventripple.activityfeed.feed.dto.FeedFilter;
import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedItemResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.repository.FeedQueryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class FeedService {

    private static final int MAX_LIMIT = 100;
    private static final int MAX_ANALYTICS_HOURS = 168;
    private static final int MAX_OFFSET_MINUTES = 840;
    private static final Duration WATERMARK_LAG = Duration.ofSeconds(5);

    private final FeedQueryRepository repository;
    private final Clock clock;

    public FeedService(FeedQueryRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public FeedPageResponse getFeed(
            String type,
            String source,
            String actorId,
            String actor,
            String from,
            String to,
            String cursorRaw,
            int limit
    ) {
        validateLimit(limit);
        FeedFilter filter = FeedFilter.fromParams(type, source, actorId, actor, from, to);
        FeedCursor cursor = (cursorRaw == null || cursorRaw.isBlank()) ? null : FeedCursor.decode(cursorRaw);

        long watermark = repository.currentWatermark(safeCutoff());
        List<FeedItemResponse> rows = repository.findFeedPage(filter, cursor, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<FeedItemResponse> items = hasMore ? rows.subList(0, limit) : rows;

        String nextCursor = null;
        if (hasMore && !items.isEmpty()) {
            FeedItemResponse last = items.get(items.size() - 1);
            nextCursor = new FeedCursor(last.occurredAt(), last.id()).encode();
        }

        return new FeedPageResponse(items, nextCursor, watermark);
    }

    @Transactional(readOnly = true)
    public FeedUpdatesResponse getUpdates(
            long since,
            String type,
            String source,
            String actorId,
            String actor,
            String from,
            String to,
            int limit
    ) {
        if (since < 0) {
            throw new IllegalArgumentException("since must be >= 0");
        }
        validateLimit(limit);
        FeedFilter filter = FeedFilter.fromParams(type, source, actorId, actor, from, to);

        long safeWatermark = repository.currentWatermark(safeCutoff());
        List<FeedItemResponse> rows = repository.findUpdates(filter, since, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<FeedItemResponse> items = hasMore ? rows.subList(0, limit) : rows;
        long responseWatermark = hasMore ? items.get(items.size() - 1).id() : safeWatermark;
        return new FeedUpdatesResponse(items, responseWatermark, hasMore);
    }

    @Transactional(readOnly = true)
    public FeedFacetsResponse getFacets() {
        return repository.findFacets();
    }

    @Transactional(readOnly = true)
    public FeedAnalyticsResponse getAnalytics(int hours, int offsetMinutes) {
        if (hours < 1 || hours > MAX_ANALYTICS_HOURS) {
            throw new IllegalArgumentException("hours must be between 1 and " + MAX_ANALYTICS_HOURS);
        }
        if (offsetMinutes < -MAX_OFFSET_MINUTES || offsetMinutes > MAX_OFFSET_MINUTES) {
            throw new IllegalArgumentException(
                    "offsetMinutes must be between -" + MAX_OFFSET_MINUTES + " and " + MAX_OFFSET_MINUTES
            );
        }
        ZoneOffset offset = ZoneOffset.ofTotalSeconds(offsetMinutes * 60);
        Instant to = Instant.now(clock).atOffset(offset).truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant();
        Instant from = to.minus(Duration.ofHours(hours));
        List<FeedAnalyticsBucket> buckets = repository.findHourlyAnalytics(from, to, offsetMinutes);
        long total = buckets.stream().mapToLong(FeedAnalyticsBucket::count).sum();
        return new FeedAnalyticsResponse(hours, from, to, buckets, total);
    }

    private Instant safeCutoff() {
        return Instant.now(clock).minus(WATERMARK_LAG).truncatedTo(ChronoUnit.MILLIS);
    }

    private void validateLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
    }
}
