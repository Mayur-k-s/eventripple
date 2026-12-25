package com.eventripple.activityfeed.event.controller;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.service.EventIngestService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EventController {

    private final EventIngestService eventIngestService;

    public EventController(EventIngestService eventIngestService) {
        this.eventIngestService = eventIngestService;
    }

    @PostMapping({"/api/events", "/api/events/test"})
    public ResponseEntity<EventAcceptedResponse> receiveEvent(@Valid @RequestBody EventRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }
}
