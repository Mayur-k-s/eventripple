package com.eventripple.activityfeed.feed.controller;

import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.service.FeedService;
import com.eventripple.activityfeed.feed.stream.FeedStreamRegistry;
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
public class FeedController {

    private final FeedService feedService;
    private final FeedStreamRegistry feedStreamRegistry;

    public FeedController(FeedService feedService, FeedStreamRegistry feedStreamRegistry) {
        this.feedService = feedService;
        this.feedStreamRegistry = feedStreamRegistry;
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

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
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
