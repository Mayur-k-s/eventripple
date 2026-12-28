package com.eventripple.activityfeed.template.controller;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateRequest;
import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateUpdateRequest;
import com.eventripple.activityfeed.template.dto.TemplateDraftPreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewResponse;
import com.eventripple.activityfeed.template.service.FeedTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "Templates", description = "Feed rendering templates with optimistic locking and preview")
public class FeedTemplateController {

    private final FeedTemplateService service;

    public FeedTemplateController(FeedTemplateService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "List feed templates")
    public PageResponse<FeedTemplateResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return service.list(page, size);
    }

    @PostMapping
    @Operation(summary = "Create feed template (ADMIN only)")
    public ResponseEntity<FeedTemplateResponse> create(@Valid @RequestBody FeedTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get feed template by id")
    public FeedTemplateResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update feed template (ADMIN only, optimistic lock via version)")
    public FeedTemplateResponse update(
            @PathVariable long id,
            @Valid @RequestBody FeedTemplateUpdateRequest request
    ) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete feed template (ADMIN only)")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/preview")
    @Operation(summary = "Preview an unsaved template", description = "Renders unsaved template text against sample event data without saving anything. Any signed-in user may call it.")
    public TemplatePreviewResponse previewDraft(@Valid @RequestBody TemplateDraftPreviewRequest request) {
        return service.previewDraft(request);
    }

    @PostMapping("/{id}/preview")
    @Operation(summary = "Preview rendered output for a template")
    public TemplatePreviewResponse preview(
            @PathVariable long id,
            @Valid @RequestBody TemplatePreviewRequest request
    ) {
        return service.preview(id, request);
    }
}
