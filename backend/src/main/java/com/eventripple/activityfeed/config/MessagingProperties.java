package com.eventripple.activityfeed.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "eventripple.messaging")
public class MessagingProperties {

    private boolean relayEnabled = true;
    private boolean dlqConsumerEnabled = true;
    private long relayIntervalMs = 1000;
    private int relayBatchSize = 100;
    private long confirmTimeoutMs = 5000;
    private int maxAttempts = 4;
    private int workDeliveryLimit = 5;
    private long dlqRetryDelayMs = 30000L;
    private long sweeperIntervalMs = 60000L;
    private long sweeperAgeMinutes = 5L;
    private int sweeperBatchSize = 100;
    private List<Long> retryDelaysMs = List.of(5000L, 30000L, 120000L);

    public boolean isRelayEnabled() {
        return relayEnabled;
    }

    public void setRelayEnabled(boolean relayEnabled) {
        this.relayEnabled = relayEnabled;
    }

    public boolean isDlqConsumerEnabled() {
        return dlqConsumerEnabled;
    }

    public void setDlqConsumerEnabled(boolean dlqConsumerEnabled) {
        this.dlqConsumerEnabled = dlqConsumerEnabled;
    }

    public int getWorkDeliveryLimit() {
        return workDeliveryLimit;
    }

    public void setWorkDeliveryLimit(int workDeliveryLimit) {
        this.workDeliveryLimit = workDeliveryLimit;
    }

    public long getDlqRetryDelayMs() {
        return dlqRetryDelayMs;
    }

    public void setDlqRetryDelayMs(long dlqRetryDelayMs) {
        this.dlqRetryDelayMs = dlqRetryDelayMs;
    }

    public long getSweeperIntervalMs() {
        return sweeperIntervalMs;
    }

    public void setSweeperIntervalMs(long sweeperIntervalMs) {
        this.sweeperIntervalMs = sweeperIntervalMs;
    }

    public long getSweeperAgeMinutes() {
        return sweeperAgeMinutes;
    }

    public void setSweeperAgeMinutes(long sweeperAgeMinutes) {
        this.sweeperAgeMinutes = sweeperAgeMinutes;
    }

    public int getSweeperBatchSize() {
        return sweeperBatchSize;
    }

    public void setSweeperBatchSize(int sweeperBatchSize) {
        this.sweeperBatchSize = sweeperBatchSize;
    }

    public long getRelayIntervalMs() {
        return relayIntervalMs;
    }

    public void setRelayIntervalMs(long relayIntervalMs) {
        this.relayIntervalMs = relayIntervalMs;
    }

    public int getRelayBatchSize() {
        return relayBatchSize;
    }

    public void setRelayBatchSize(int relayBatchSize) {
        this.relayBatchSize = relayBatchSize;
    }

    public long getConfirmTimeoutMs() {
        return confirmTimeoutMs;
    }

    public void setConfirmTimeoutMs(long confirmTimeoutMs) {
        this.confirmTimeoutMs = confirmTimeoutMs;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public List<Long> getRetryDelaysMs() {
        return retryDelaysMs;
    }

    public void setRetryDelaysMs(List<Long> retryDelaysMs) {
        this.retryDelaysMs = retryDelaysMs;
    }
}
