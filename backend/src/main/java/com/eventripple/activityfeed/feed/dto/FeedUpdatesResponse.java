package com.eventripple.activityfeed.feed.dto;

import java.util.List;

public record FeedUpdatesResponse(
        List<FeedItemResponse> items,
        long watermark,
        boolean hasMore
) {
    public FeedUpdatesResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
