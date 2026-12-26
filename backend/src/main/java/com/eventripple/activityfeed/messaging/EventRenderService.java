package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.notify.SlackTextEscaper;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.render.RenderedFeed;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

@Service
public class EventRenderService {

    private final ActivityEventRepository activityEventRepository;
    private final FeedTemplateRepository feedTemplateRepository;
    private final TemplateRenderer templateRenderer;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public EventRenderService(
            ActivityEventRepository activityEventRepository,
            FeedTemplateRepository feedTemplateRepository,
            TemplateRenderer templateRenderer,
            JdbcTemplate jdbcTemplate,
            Clock clock
    ) {
        this.activityEventRepository = activityEventRepository;
        this.feedTemplateRepository = feedTemplateRepository;
        this.templateRenderer = templateRenderer;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Transactional(timeout = 3)
    public void process(long eventId) {
        ActivityEvent event = activityEventRepository.findByIdForUpdate(eventId)
                .orElse(null);
        if (event == null) {
            return;
        }
        if (event.getStatus() == EventStatus.PROCESSED || event.getStatus() == EventStatus.FAILED) {
            return;
        }

        Optional<FeedTemplate> templateOpt = feedTemplateRepository.findByEventType(event.getType());
        RenderedFeed rendered = templateRenderer.render(event, templateOpt);

        LocalDateTime occurredAtUtc = LocalDateTime.ofInstant(event.getOccurredAt(), ZoneOffset.UTC);
        LocalDateTime createdAtUtc = LocalDateTime.ofInstant(
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS),
                ZoneOffset.UTC
        );

        jdbcTemplate.update(
                """
                INSERT INTO feed_item (
                    occurred_at, event_id, source, type, actor, actor_id,
                    subject, rendered_text, icon, notable, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                occurredAtUtc,
                event.getId(),
                event.getSource(),
                event.getType(),
                event.getActor(),
                event.getActorId(),
                event.getSubject(),
                rendered.text(),
                rendered.icon(),
                rendered.notable(),
                createdAtUtc
        );

        upsertFacets(event);
        if (rendered.notable()) {
            String escaped = TemplateRenderer.truncate(
                    SlackTextEscaper.escape(rendered.text()),
                    TemplateRenderer.MAX_RENDERED_LENGTH
            );
            jdbcTemplate.update(
                    """
                    INSERT INTO notification_delivery (event_id, message, status, attempts, next_attempt_at)
                    VALUES (?, ?, 'PENDING', 0, ?)
                    """,
                    event.getId(),
                    escaped,
                    createdAtUtc
            );
        }
        event.markProcessed();
    }

    private void upsertFacets(ActivityEvent event) {
        upsertFacet("type", event.getType(), null);
        upsertFacet("source", event.getSource(), null);

        if (event.getActorId() != null && !event.getActorId().isBlank()) {
            String label = (event.getActor() != null && !event.getActor().isBlank())
                    ? event.getActor()
                    : event.getActorId();
            upsertFacet("actor_id", event.getActorId(), label);
        } else if (event.getActor() != null && !event.getActor().isBlank()) {
            upsertFacet("actor", event.getActor(), event.getActor());
        }
    }

    private void upsertFacet(String kind, String value, String label) {
        jdbcTemplate.update(
                """
                INSERT INTO feed_facet (kind, value, label)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE label = COALESCE(VALUES(label), label)
                """,
                kind,
                value,
                label
        );
    }
}
