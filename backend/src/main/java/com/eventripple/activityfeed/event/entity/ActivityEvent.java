package com.eventripple.activityfeed.event.entity;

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
@Table(name = "activity_event")
public class ActivityEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source", nullable = false, length = 64)
    private String source;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(name = "type", nullable = false, length = 100)
    private String type;

    @Column(name = "actor", length = 128)
    private String actor;

    @Column(name = "actor_id", length = 128)
    private String actorId;

    @Column(name = "subject", length = 255)
    private String subject;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "data", columnDefinition = "json")
    private String data;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private EventStatus status = EventStatus.RECEIVED;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    protected ActivityEvent() {
    }

    public ActivityEvent(
            String source,
            String externalId,
            String type,
            String actor,
            String actorId,
            String subject,
            Instant occurredAt,
            String data,
            Instant receivedAt
    ) {
        this.source = source;
        this.externalId = externalId;
        this.type = type;
        this.actor = actor;
        this.actorId = actorId;
        this.subject = subject;
        this.occurredAt = occurredAt;
        this.data = data;
        this.receivedAt = receivedAt;
        this.status = EventStatus.RECEIVED;
        this.attempts = 0;
    }

    public Long getId() {
        return id;
    }

    public String getSource() {
        return source;
    }

    public String getExternalId() {
        return externalId;
    }

    public String getType() {
        return type;
    }

    public String getActor() {
        return actor;
    }

    public String getActorId() {
        return actorId;
    }

    public String getSubject() {
        return subject;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getData() {
        return data;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public EventStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void markProcessed() {
        this.status = EventStatus.PROCESSED;
        this.failureReason = null;
    }

    public int incrementAttempts() {
        this.attempts += 1;
        return this.attempts;
    }

    public void markFailed(String failureReason) {
        this.status = EventStatus.FAILED;
        this.failureReason = failureReason;
    }

    public void resetForReplay() {
        this.status = EventStatus.RECEIVED;
        this.attempts = 0;
        this.failureReason = null;
    }
}
