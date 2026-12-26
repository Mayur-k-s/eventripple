package com.eventripple.activityfeed.template.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

@Entity
@Table(name = "feed_template")
public class FeedTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "template", nullable = false, length = 500)
    private String template;

    @Column(name = "icon", length = 32)
    private String icon;

    @Column(name = "notable", nullable = false)
    private boolean notable;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FeedTemplate() {
    }

    public FeedTemplate(String eventType, String template, String icon, boolean notable, Instant updatedAt) {
        this.eventType = eventType;
        this.template = template;
        this.icon = icon;
        this.notable = notable;
        this.updatedAt = updatedAt;
    }

    public void update(String eventType, String template, String icon, boolean notable, Instant updatedAt) {
        this.eventType = eventType;
        this.template = template;
        this.icon = icon;
        this.notable = notable;
        this.updatedAt = updatedAt;
    }

    public Long getId() {
        return id;
    }

    public String getEventType() {
        return eventType;
    }

    public String getTemplate() {
        return template;
    }

    public String getIcon() {
        return icon;
    }

    public boolean isNotable() {
        return notable;
    }

    public long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
