package com.eventripple.activityfeed.event.controller;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.service.EventIngestService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

@RestController
public class EventController {

    private final EventIngestService eventIngestService;

    public EventController(EventIngestService eventIngestService) {
        this.eventIngestService = eventIngestService;
    }

    @PostMapping("/api/events")
    public ResponseEntity<EventAcceptedResponse> receiveEvent(
            @Valid @RequestBody EventRequest request,
            Authentication authentication
    ) {
        if (authentication != null && !hasRole(authentication, "ROLE_ADMIN")) {
            if (authentication.getPrincipal() instanceof Jwt jwt) {
                String subject = jwt.getSubject();
                if (!Objects.equals(subject, request.source())) {
                    throw new AccessDeniedException("Service token subject does not match event source");
                }
            }
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }

    @PostMapping("/api/events/test")
    public ResponseEntity<EventAcceptedResponse> receiveTestEvent(@Valid @RequestBody EventRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(eventIngestService.ingest(request));
    }

    private boolean hasRole(Authentication authentication, String role) {
        return authentication.getAuthorities().stream()
                .anyMatch(a -> role.equals(a.getAuthority()));
    }
}
