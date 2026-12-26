package com.eventripple.activityfeed.feed.controller;

import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.service.FeedService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/feed")
public class FeedController {

    private final FeedService feedService;

    public FeedController(FeedService feedService) {
        this.feedService = feedService;
    }

    @GetMapping
    public FeedPageResponse getFeed(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return feedService.getFeed(type, source, actorId, actor, from, to, cursor, limit);
    }

    @GetMapping("/updates")
    public FeedUpdatesResponse getUpdates(
            @RequestParam long since,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return feedService.getUpdates(since, type, source, actorId, actor, from, to, limit);
    }

    @GetMapping("/facets")
    public FeedFacetsResponse getFacets() {
        return feedService.getFacets();
    }
}
