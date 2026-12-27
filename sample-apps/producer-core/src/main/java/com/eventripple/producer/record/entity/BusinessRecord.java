package com.eventripple.producer.record.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "business_record")
public class BusinessRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source", nullable = false, length = 64)
    private String source;

    @Column(name = "type", nullable = false, length = 100)
    private String type;

    @Column(name = "actor", length = 128)
    private String actor;

    @Column(name = "actor_id", length = 128)
    private String actorId;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "data", columnDefinition = "json")
    private String data;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected BusinessRecord() {
    }

    public BusinessRecord(
            String source,
            String type,
            String actor,
            String actorId,
            String subject,
            String data,
            Instant occurredAt,
            Instant createdAt
    ) {
        this.source = source;
        this.type = type;
        this.actor = actor;
        this.actorId = actorId;
        this.subject = subject;
        this.data = data;
        this.occurredAt = occurredAt;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getSource() {
        return source;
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

    public String getData() {
        return data;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}