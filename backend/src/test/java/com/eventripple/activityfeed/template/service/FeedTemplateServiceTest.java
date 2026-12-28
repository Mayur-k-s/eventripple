package com.eventripple.activityfeed.template.service;

import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.dto.FeedTemplateRequest;
import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.dto.FeedTemplateUpdateRequest;
import com.eventripple.activityfeed.template.dto.TemplateDraftPreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.dto.TemplatePreviewResponse;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.mapper.FeedTemplateMapper;
import com.eventripple.activityfeed.template.render.RenderedFeed;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FeedTemplateServiceTest {

    private final Instant now = Instant.parse("2026-12-27T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void listGetCreateUpdateDeleteAndPreview() {
        FeedTemplateRepository repo = mock(FeedTemplateRepository.class);
        FeedTemplateMapper mapper = new FeedTemplateMapper();
        TemplateRenderer renderer = mock(TemplateRenderer.class);
        FeedTemplateService service = new FeedTemplateService(repo, mapper, renderer, clock);

        FeedTemplate saved = new FeedTemplate("invoice.created", "{{actor}} created {{subject}}", "File", true, now);
        when(repo.findAll(any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(saved)));
        PageResponse<FeedTemplateResponse> page = service.list(0, 10);
        assertThat(page.items()).hasSize(1);
        assertThat(page.totalElements()).isEqualTo(1);

        when(repo.findByEventType("invoice.created")).thenReturn(Optional.empty());
        when(repo.saveAndFlush(any(FeedTemplate.class))).thenAnswer(inv -> inv.getArgument(0));
        FeedTemplateResponse created = service.create(new FeedTemplateRequest("invoice.created", "{{actor}}", "   ", true));
        assertThat(created.eventType()).isEqualTo("invoice.created");
        assertThat(created.icon()).isNull();
        assertThat(created.updatedAt()).isEqualTo(now);

        assertThat(service.list(0, 1).items()).hasSize(1);
        assertThat(service.list(0, 100).items()).hasSize(1);

        when(repo.findById(1L)).thenReturn(Optional.of(saved));
        assertThat(service.get(1L).eventType()).isEqualTo("invoice.created");

        FeedTemplateResponse updated = service.update(1L, new FeedTemplateUpdateRequest(
                "invoice.paid", "{{actor}} paid {{subject}}", "Card", false, 0L));
        assertThat(updated.eventType()).isEqualTo("invoice.paid");
        assertThat(updated.icon()).isEqualTo("Card");
        assertThat(updated.notable()).isFalse();

        when(renderer.render(any(ActivityEvent.class), eq(Optional.of(saved))))
                .thenReturn(new RenderedFeed("Asha paid INV-1", "Card", false));
        TemplatePreviewResponse preview = service.preview(1L, new TemplatePreviewRequest(
                "billing", "invoice.paid", "2026-12-27T12:00:00Z", "Asha", "u-1", "INV-1", null));
        assertThat(preview.text()).isEqualTo("Asha paid INV-1");

        service.delete(1L);
        verify(repo).delete(saved);
    }

    @Test
    void enforcesValidationConflictAndNotFound() {
        FeedTemplateRepository repo = mock(FeedTemplateRepository.class);
        FeedTemplateService service = new FeedTemplateService(repo, new FeedTemplateMapper(), mock(TemplateRenderer.class), clock);

        assertThatThrownBy(() -> service.list(-1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(0, 101)).isInstanceOf(IllegalArgumentException.class);

        when(repo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(99L)).isInstanceOf(ResourceNotFoundException.class);

        FeedTemplate existing = new FeedTemplate("a.b", "{{subject}}", null, false, now);
        when(repo.findByEventType("a.b")).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.create(new FeedTemplateRequest("a.b", "t", null, false)))
                .isInstanceOf(ConflictException.class);

        when(repo.findByEventType("c.d")).thenReturn(Optional.empty());
        SQLException dupKey = new SQLException("Duplicate entry for key 'uq_feed_template_event_type'", "23000", 1062);
        when(repo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup", dupKey));
        assertThatThrownBy(() -> service.create(new FeedTemplateRequest("c.d", "t", null, false)))
                .isInstanceOf(ConflictException.class);

        when(repo.findById(1L)).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.update(1L, new FeedTemplateUpdateRequest("a.b", "t", null, false, 99L)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.update(1L, new FeedTemplateUpdateRequest("c.d", "t", null, false, 0L)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewDraftRendersWithoutTouchingRepository() {
        FeedTemplateRepository repo = mock(FeedTemplateRepository.class);
        TemplateRenderer renderer = mock(TemplateRenderer.class);
        FeedTemplateService service = new FeedTemplateService(repo, new FeedTemplateMapper(), renderer, clock);

        when(renderer.render(any(ActivityEvent.class), any(Optional.class)))
                .thenReturn(new RenderedFeed("Payment of \u20b912,000 received from Acme", null, true));

        TemplatePreviewResponse resp = service.previewDraft(new TemplateDraftPreviewRequest(
                null,
                "Payment of {{data.amount|money:data.currency}} received from {{subject}}",
                "   ",
                true,
                new TemplatePreviewRequest("billing", "invoice.paid", null, "Asha", "u-1", "Acme", null)
        ));

        assertThat(resp.text()).isEqualTo("Payment of \u20b912,000 received from Acme");
        assertThat(resp.icon()).isNull();
        assertThat(resp.notable()).isTrue();
        verifyNoInteractions(repo);
    }
}
