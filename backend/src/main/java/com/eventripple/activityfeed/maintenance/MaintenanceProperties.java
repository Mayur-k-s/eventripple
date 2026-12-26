package com.eventripple.activityfeed.maintenance;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventripple.maintenance")
public class MaintenanceProperties {

    private boolean enabled = true;
    private long partitionIntervalMs = 86_400_000L;
    private int partitionMonthsAhead = 3;
    private long outboxCleanupIntervalMs = 3_600_000L;
    private int outboxRetentionDays = 7;
    private int outboxCleanupBatchSize = 1000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getPartitionIntervalMs() {
        return partitionIntervalMs;
    }

    public void setPartitionIntervalMs(long partitionIntervalMs) {
        this.partitionIntervalMs = partitionIntervalMs;
    }

    public int getPartitionMonthsAhead() {
        return partitionMonthsAhead;
    }

    public void setPartitionMonthsAhead(int partitionMonthsAhead) {
        this.partitionMonthsAhead = partitionMonthsAhead;
    }

    public long getOutboxCleanupIntervalMs() {
        return outboxCleanupIntervalMs;
    }

    public void setOutboxCleanupIntervalMs(long outboxCleanupIntervalMs) {
        this.outboxCleanupIntervalMs = outboxCleanupIntervalMs;
    }

    public int getOutboxRetentionDays() {
        return outboxRetentionDays;
    }

    public void setOutboxRetentionDays(int outboxRetentionDays) {
        this.outboxRetentionDays = outboxRetentionDays;
    }

    public int getOutboxCleanupBatchSize() {
        return outboxCleanupBatchSize;
    }

    public void setOutboxCleanupBatchSize(int outboxCleanupBatchSize) {
        this.outboxCleanupBatchSize = outboxCleanupBatchSize;
    }
}
