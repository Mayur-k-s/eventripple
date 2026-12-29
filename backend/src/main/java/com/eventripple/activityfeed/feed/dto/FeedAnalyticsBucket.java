package com.eventripple.activityfeed.feed.dto;

import java.time.Instant;

public record FeedAnalyticsBucket(
        Instant hour,
        String source,
        long count
) {
}
