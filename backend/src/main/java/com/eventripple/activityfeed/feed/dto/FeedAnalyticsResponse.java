package com.eventripple.activityfeed.feed.dto;

import java.time.Instant;
import java.util.List;

public record FeedAnalyticsResponse(
        int hours,
        Instant from,
        Instant to,
        List<FeedAnalyticsBucket> buckets,
        long total
) {
}
