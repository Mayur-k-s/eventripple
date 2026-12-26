package com.eventripple.activityfeed.feed.dto;

import java.util.List;

public record FeedPageResponse(
        List<FeedItemResponse> items,
        String nextCursor,
        long watermark
) {
    public FeedPageResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
