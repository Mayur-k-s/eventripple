package com.eventripple.activityfeed.template.controller;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateRequest;
import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateUpdateRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewResponse;
import com.eventripple.activityfeed.template.service.FeedTemplateService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/feed-templates")
public class FeedTemplateController {

    private final FeedTemplateService service;

    public FeedTemplateController(FeedTemplateService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<FeedTemplateResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return service.list(page, size);
    }

    @PostMapping
    public ResponseEntity<FeedTemplateResponse> create(@Valid @RequestBody FeedTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @GetMapping("/{id}")
    public FeedTemplateResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    public FeedTemplateResponse update(
            @PathVariable long id,
            @Valid @RequestBody FeedTemplateUpdateRequest request
    ) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/preview")
    public TemplatePreviewResponse preview(
            @PathVariable long id,
            @Valid @RequestBody TemplatePreviewRequest request
    ) {
        return service.preview(id, request);
    }
}
