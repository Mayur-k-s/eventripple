package com.eventripple.activityfeed.failedevent.controller;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.failedevent.dto.FailedEventResponse;
import com.eventripple.activityfeed.failedevent.dto.ReplayFailedEventResponse;
import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/failed-events")
@Tag(name = "Failed Events", description = "Inspect dead-lettered events and replay them safely")
public class FailedEventController {

    private final FailedEventService failedEventService;

    public FailedEventController(FailedEventService failedEventService) {
        this.failedEventService = failedEventService;
    }

    @GetMapping
    @Operation(summary = "List failed events", description = "Paged list of failed events without raw payloads.")
    public PageResponse<FailedEventResponse> list(
            @RequestParam(required = false) FailedEventStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return failedEventService.list(status, page, size);
    }

    @PostMapping("/{id}/replay")
    @Operation(summary = "Replay a failed event (ADMIN only)", description = "Resets the event to RECEIVED/attempts=0 and adds an outbox row in one transaction. Returns 409 for broken messages or already-replayed rows.")
    public ResponseEntity<ReplayFailedEventResponse> replay(@PathVariable long id) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(failedEventService.replay(id));
    }
}
