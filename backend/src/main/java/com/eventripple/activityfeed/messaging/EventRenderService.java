package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.feed.dto.FeedItemResponse;
import com.eventripple.activityfeed.feed.stream.FeedItemCreatedEvent;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.render.RenderedFeed;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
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
    private final ApplicationEventPublisher eventPublisher;

    public EventRenderService(
            ActivityEventRepository activityEventRepository,
            FeedTemplateRepository feedTemplateRepository,
            TemplateRenderer templateRenderer,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            ApplicationEventPublisher eventPublisher
    ) {
        this.activityEventRepository = activityEventRepository;
        this.feedTemplateRepository = feedTemplateRepository;
        this.templateRenderer = templateRenderer;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(timeout = 3)
    public void process(long eventId) {
        ActivityEvent event = activityEventRepository.findByIdForUpdate(eventId)
                .orElse(null);
        if (event == null || isTerminal(event)) {
            return;
        }

        Optional<FeedTemplate> templateOpt = feedTemplateRepository.findByEventType(event.getType());
        RenderedFeed rendered = templateRenderer.render(event, templateOpt);

        LocalDateTime occurredAtUtc = LocalDateTime.ofInstant(event.getOccurredAt(), ZoneOffset.UTC);
        LocalDateTime createdAtUtc = LocalDateTime.ofInstant(
                Instant.now(clock).truncatedTo(ChronoUnit.MILLIS),
                ZoneOffset.UTC
        );

        long feedItemId = insertFeedItem(event, rendered, occurredAtUtc, createdAtUtc);
        upsertFacets(event);
        insertNotificationIfNotable(event, rendered, createdAtUtc);
        event.markProcessed();

        // Published strictly after commit by FeedLivePublisher (@TransactionalEventListener).
        publishLiveFeedItem(feedItemId, event, rendered);
    }

    private boolean isTerminal(ActivityEvent event) {
        return event.getStatus() == EventStatus.PROCESSED || event.getStatus() == EventStatus.FAILED;
    }

    private long insertFeedItem(
            ActivityEvent event,
            RenderedFeed rendered,
            LocalDateTime occurredAtUtc,
            LocalDateTime createdAtUtc
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO feed_item (
                        occurred_at, event_id, source, type, actor, actor_id,
                        subject, rendered_text, icon, notable, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setObject(1, occurredAtUtc);
            ps.setLong(2, event.getId());
            ps.setString(3, event.getSource());
            ps.setString(4, event.getType());
            ps.setString(5, event.getActor());
            ps.setString(6, event.getActorId());
            ps.setString(7, event.getSubject());
            ps.setString(8, rendered.text());
            ps.setString(9, rendered.icon());
            ps.setBoolean(10, rendered.notable());
            ps.setObject(11, createdAtUtc);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    private void insertNotificationIfNotable(
            ActivityEvent event,
            RenderedFeed rendered,
            LocalDateTime createdAtUtc
    ) {
        if (!rendered.notable()) {
            return;
        }
        String message = TemplateRenderer.truncate(
                rendered.text(),
                TemplateRenderer.MAX_RENDERED_LENGTH
        );
        jdbcTemplate.update(
                """
                INSERT INTO notification_delivery (event_id, message, status, attempts, next_attempt_at)
                VALUES (?, ?, 'PENDING', 0, ?)
                """,
                event.getId(),
                message,
                createdAtUtc
        );
    }

    private void publishLiveFeedItem(long feedItemId, ActivityEvent event, RenderedFeed rendered) {
        eventPublisher.publishEvent(new FeedItemCreatedEvent(new FeedItemResponse(
                feedItemId,
                event.getId(),
                event.getOccurredAt(),
                event.getSource(),
                event.getType(),
                event.getActor(),
                event.getActorId(),
                event.getSubject(),
                rendered.text(),
                rendered.icon(),
                rendered.notable()
        )));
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
