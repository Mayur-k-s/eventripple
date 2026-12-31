package com.eventripple.activityfeed.feed.controller;

import com.eventripple.activityfeed.feed.dto.FeedAnalyticsResponse;
import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.service.FeedService;
import com.eventripple.activityfeed.feed.stream.FeedStreamRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/feed")
@Tag(name = "Feed", description = "Keyset-paged feed queries, updates catch-up, facets, and live SSE stream")
public class FeedController {

    private final FeedService feedService;
    private final FeedStreamRegistry feedStreamRegistry;

    public FeedController(FeedService feedService, FeedStreamRegistry feedStreamRegistry) {
        this.feedService = feedService;
        this.feedStreamRegistry = feedStreamRegistry;
    }

    @GetMapping
    @Operation(summary = "List feed items", description = "Keyset cursor paging on (occurred_at, id). Pass actorId OR actor (not both). Limit default 50, max 100.")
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
    @Operation(summary = "Fetch feed updates since watermark", description = "Returns items with id > since immediately; returned watermark lags by 5 seconds to catch late commits. Clients deduplicate by id.")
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
    @Operation(summary = "List filter facets", description = "Returns known types, sources, and actors (with optional display labels) from feed_facet.")
    public FeedFacetsResponse getFacets() {
        return feedService.getFacets();
    }

    @GetMapping("/analytics")
    @Operation(summary = "Hourly event counts by source", description = "Aggregates feed_item over the trailing window (1-168 hours, default 24) using the PRIMARY index range scan. Optional offsetMinutes (-840 to 840, default 0) aligns buckets to local hours while keeping bucket timestamps as UTC instants.")
    public FeedAnalyticsResponse getAnalytics(
            @RequestParam(defaultValue = "24") int hours,
            @RequestParam(defaultValue = "0") int offsetMinutes
    ) {
        return feedService.getAnalytics(hours, offsetMinutes);
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Stream live feed items (SSE)", description = "Authorization header only (token query params rejected). 25s heartbeat. On reconnect call GET /api/feed/updates with your last watermark.")
    public SseEmitter streamFeed(
            HttpServletRequest request,
            HttpServletResponse response,
            @AuthenticationPrincipal Jwt jwt
    ) {
        if (request.getParameter("token") != null || request.getParameter("access_token") != null) {
            throw new IllegalArgumentException("JWT token must be sent in the Authorization header, not in the URL");
        }
        if (jwt == null || jwt.getExpiresAt() == null) {
            throw new IllegalArgumentException("JWT must include an exp claim");
        }
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return feedStreamRegistry.register(jwt.getExpiresAt());
    }
}
