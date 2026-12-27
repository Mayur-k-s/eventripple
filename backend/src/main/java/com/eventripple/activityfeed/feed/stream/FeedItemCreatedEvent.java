package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.feed.dto.FeedItemResponse;

public record FeedItemCreatedEvent(FeedItemResponse item) {
}