package com.eventripple.activityfeed.event.controller;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.service.EventIngestService;
import com.eventripple.activityfeed.event.service.EventSourceAuthorizer;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EventController {

    private final EventIngestService eventIngestService;
    private final EventSourceAuthorizer eventSourceAuthorizer;

    public EventController(
            EventIngestService eventIngestService,
            EventSourceAuthorizer eventSourceAuthorizer
    ) {
        this.eventIngestService = eventIngestService;
        this.eventSourceAuthorizer = eventSourceAuthorizer;
    }

    @PostMapping("/api/events")
    public ResponseEntity<EventAcceptedResponse> receiveEvent(
            @Valid @RequestBody EventRequest request,
            Authentication authentication
    ) {
        eventSourceAuthorizer.verifyCanPublish(request, authentication);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }

    @PostMapping("/api/events/test")
    public ResponseEntity<EventAcceptedResponse> receiveTestEvent(@Valid @RequestBody EventRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }
}
