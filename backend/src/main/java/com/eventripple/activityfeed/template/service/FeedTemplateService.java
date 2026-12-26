package com.eventripple.activityfeed.template.service;

import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.dto.FeedTemplateRequest;
import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateUpdateRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewResponse;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.mapper.FeedTemplateMapper;
import com.eventripple.activityfeed.template.render.RenderedFeed;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

@Service
public class FeedTemplateService {

    private static final int MYSQL_DUPLICATE_KEY_ERROR = 1062;
    private static final int MAX_PAGE_SIZE = 100;

    private final FeedTemplateRepository repository;
    private final FeedTemplateMapper mapper;
    private final TemplateRenderer renderer;
    private final Clock clock;

    public FeedTemplateService(
            FeedTemplateRepository repository,
            FeedTemplateMapper mapper,
            TemplateRenderer renderer,
            Clock clock
    ) {
        this.repository = repository;
        this.mapper = mapper;
        this.renderer = renderer;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<FeedTemplateResponse> list(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        Page<FeedTemplate> result = repository.findAll(PageRequest.of(page, size, Sort.by("eventType").ascending()));
        return new PageResponse<>(
                result.getContent().stream().map(mapper::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public FeedTemplateResponse get(long id) {
        return mapper.toResponse(findOrThrow(id));
    }

    @Transactional
    public FeedTemplateResponse create(FeedTemplateRequest request) {
        if (repository.findByEventType(request.eventType()).isPresent()) {
            throw new ConflictException("Template already exists for eventType: " + request.eventType());
        }
        Instant now = nowUtcMillis();
        FeedTemplate entity = new FeedTemplate(
                request.eventType(),
                request.template(),
                normalizeBlankToNull(request.icon()),
                request.notable(),
                now
        );
        try {
            return mapper.toResponse(repository.saveAndFlush(entity));
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateEventType(ex)) {
                throw new ConflictException("Template already exists for eventType: " + request.eventType());
            }
            throw ex;
        }
    }

    @Transactional
    public FeedTemplateResponse update(long id, FeedTemplateUpdateRequest request) {
        FeedTemplate entity = findOrThrow(id);
        if (entity.getVersion() != request.version()) {
            throw new ConflictException("Template was modified by another request. Reload and try again.");
        }
        entity.update(
                request.eventType(),
                request.template(),
                normalizeBlankToNull(request.icon()),
                request.notable(),
                nowUtcMillis()
        );
        try {
            return mapper.toResponse(repository.saveAndFlush(entity));
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateEventType(ex)) {
                throw new ConflictException("Template already exists for eventType: " + request.eventType());
            }
            throw ex;
        }
    }

    @Transactional
    public void delete(long id) {
        FeedTemplate entity = findOrThrow(id);
        repository.delete(entity);
    }

    @Transactional(readOnly = true)
    public TemplatePreviewResponse preview(long id, TemplatePreviewRequest request) {
        FeedTemplate template = findOrThrow(id);
        Instant now = nowUtcMillis();
        Instant occurredAt = (request.occurredAt() != null && !request.occurredAt().isBlank())
                ? OffsetDateTime.parse(request.occurredAt()).toInstant().truncatedTo(ChronoUnit.MILLIS)
                : now;
        String dataJson = (request.data() != null && !request.data().isNull())
                ? request.data().toString()
                : null;
        ActivityEvent sample = new ActivityEvent(
                request.source(),
                "preview",
                request.type() != null ? request.type() : template.getEventType(),
                request.actor(),
                request.actorId(),
                request.subject(),
                occurredAt,
                dataJson,
                now
        );
        RenderedFeed rendered = renderer.render(sample, Optional.of(template));
        return new TemplatePreviewResponse(rendered.text(), rendered.icon(), rendered.notable());
    }

    private FeedTemplate findOrThrow(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Template not found: " + id));
    }

    private Instant nowUtcMillis() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private String normalizeBlankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private boolean isDuplicateEventType(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx
                    && sqlEx.getErrorCode() == MYSQL_DUPLICATE_KEY_ERROR
                    && sqlEx.getMessage() != null
                    && sqlEx.getMessage().toLowerCase().contains("uq_feed_template_event_type")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
