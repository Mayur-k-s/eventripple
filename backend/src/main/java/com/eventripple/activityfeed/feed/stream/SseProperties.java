package com.eventripple.activityfeed.feed.stream;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventripple.sse")
public class SseProperties {

    private boolean enabled = true;
    private long heartbeatIntervalMs = 25_000L;
    private int clientQueueCapacity = 64;
    private int maxConnections = 500;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getHeartbeatIntervalMs() {
        return heartbeatIntervalMs;
    }

    public void setHeartbeatIntervalMs(long heartbeatIntervalMs) {
        this.heartbeatIntervalMs = heartbeatIntervalMs;
    }

    public int getClientQueueCapacity() {
        return clientQueueCapacity;
    }

    public void setClientQueueCapacity(int clientQueueCapacity) {
        this.clientQueueCapacity = clientQueueCapacity;
    }

    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }
}