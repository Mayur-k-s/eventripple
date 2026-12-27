package com.eventripple.activityfeed.failedevent.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "failed_event")
public class FailedEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id")
    private Long eventId;

    @Column(name = "source", length = 64)
    private String source;

    @Column(name = "external_id", length = 128)
    private String externalId;

    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private FailedEventStatus status = FailedEventStatus.FAILED;

    @Column(name = "failed_at", nullable = false)
    private Instant failedAt;

    @Column(name = "replayed_at")
    private Instant replayedAt;

    protected FailedEvent() {
    }

    public FailedEvent(
            Long eventId,
            String source,
            String externalId,
            String payload,
            String reason,
            Instant failedAt
    ) {
        this.eventId = eventId;
        this.source = source;
        this.externalId = externalId;
        this.payload = payload;
        this.reason = reason;
        this.status = FailedEventStatus.FAILED;
        this.failedAt = failedAt;
    }

    public Long getId() {
        return id;
    }

    public Long getEventId() {
        return eventId;
    }

    public String getSource() {
        return source;
    }

    public String getExternalId() {
        return externalId;
    }

    public String getPayload() {
        return payload;
    }

    public String getReason() {
        return reason;
    }

    public FailedEventStatus getStatus() {
        return status;
    }

    public Instant getFailedAt() {
        return failedAt;
    }

    public Instant getReplayedAt() {
        return replayedAt;
    }

    public void markReplayed(Instant replayedAt) {
        this.status = FailedEventStatus.REPLAYED;
        this.replayedAt = replayedAt;
    }
}
