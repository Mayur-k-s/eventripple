package com.eventripple.activityfeed.event.controller;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventDetailResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.service.EventDetailService;
import com.eventripple.activityfeed.event.service.EventIngestService;
import com.eventripple.activityfeed.event.service.EventSourceAuthorizer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Events", description = "Event ingestion endpoints with deduplication and transactional outbox")
public class EventController {

    private final EventIngestService eventIngestService;
    private final EventDetailService eventDetailService;
    private final EventSourceAuthorizer eventSourceAuthorizer;

    public EventController(
            EventIngestService eventIngestService,
            EventDetailService eventDetailService,
            EventSourceAuthorizer eventSourceAuthorizer
    ) {
        this.eventIngestService = eventIngestService;
        this.eventDetailService = eventDetailService;
        this.eventSourceAuthorizer = eventSourceAuthorizer;
    }

    @PostMapping("/api/events")
    @Operation(summary = "Ingest an activity event", description = "ADMIN or matching SERVICE token (subject must equal source). Saves event and outbox row in one transaction; duplicates return 202 with existing row.")
    public ResponseEntity<EventAcceptedResponse> receiveEvent(
            @Valid @RequestBody EventRequest request,
            Authentication authentication
    ) {
        eventSourceAuthorizer.verifyCanPublish(request, authentication);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }

    @PostMapping("/api/events/test")
    @Operation(summary = "Ingest a test event (ADMIN only)", description = "Same body and processing logic as POST /api/events, restricted to ADMIN tokens.")
    public ResponseEntity<EventAcceptedResponse> receiveTestEvent(@Valid @RequestBody EventRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }

    @GetMapping("/api/events/{id}")
    @Operation(summary = "Get event detail", description = "ADMIN and USER tokens may inspect processing status and Slack delivery summary. Raw data, failureReason, and Slack lastError are returned for ADMIN only.")
    public EventDetailResponse getEventDetail(@PathVariable Long id, Authentication authentication) {
        boolean isAdmin = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        return eventDetailService.getById(id, isAdmin);
    }
}
