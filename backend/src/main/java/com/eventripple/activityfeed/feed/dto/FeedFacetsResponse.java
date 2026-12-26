package com.eventripple.activityfeed.feed.dto;

import java.util.List;

public record FeedFacetsResponse(
        List<String> types,
        List<String> sources,
        List<FacetActorResponse> actors
) {
    public FeedFacetsResponse {
        types = types == null ? List.of() : List.copyOf(types);
        sources = sources == null ? List.of() : List.copyOf(sources);
        actors = actors == null ? List.of() : List.copyOf(actors);
    }
}
