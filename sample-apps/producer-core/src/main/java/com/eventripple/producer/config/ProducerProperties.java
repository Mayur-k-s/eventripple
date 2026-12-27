package com.eventripple.producer.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "producer")
public class ProducerProperties {

    private String source;
    private String aggregatorUrl = "http://127.0.0.1:8081";
    private String serviceToken;
    private boolean senderEnabled = true;
    private long pollIntervalMs = 1000L;
    private int batchSize = 5;
    private int connectTimeoutMs = 2000;
    private int readTimeoutMs = 3000;
    private long leaseSeconds = 60L;
    private long baseBackoffSeconds = 1L;
    private long maxBackoffSeconds = 60L;

    @PostConstruct
    public void validate() {
        if (source == null || source.isBlank()) {
            throw new IllegalStateException("PRODUCER_SOURCE must be set");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("producer.batch-size must be >= 1");
        }
        if (connectTimeoutMs < 1 || readTimeoutMs < 1) {
            throw new IllegalStateException("connect-timeout-ms and read-timeout-ms must be >= 1");
        }
        if (leaseSeconds < 1) {
            throw new IllegalStateException("producer.lease-seconds must be >= 1");
        }
        long worstCaseBatchMs = (long) batchSize * ((long) connectTimeoutMs + (long) readTimeoutMs);
        long leaseMs = leaseSeconds * 1000L;
        if (worstCaseBatchMs >= leaseMs) {
            throw new IllegalStateException(
                    "Invalid producer timing: batchSize * (connectTimeoutMs + readTimeoutMs) = "
                            + worstCaseBatchMs + "ms must be strictly less than leaseSeconds = " + leaseMs + "ms"
            );
        }
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getAggregatorUrl() {
        return aggregatorUrl;
    }

    public void setAggregatorUrl(String aggregatorUrl) {
        this.aggregatorUrl = aggregatorUrl;
    }

    public String getServiceToken() {
        return serviceToken;
    }

    public void setServiceToken(String serviceToken) {
        this.serviceToken = serviceToken;
    }

    public boolean isSenderEnabled() {
        return senderEnabled;
    }

    public void setSenderEnabled(boolean senderEnabled) {
        this.senderEnabled = senderEnabled;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public long getLeaseSeconds() {
        return leaseSeconds;
    }

    public void setLeaseSeconds(long leaseSeconds) {
        this.leaseSeconds = leaseSeconds;
    }

    public long getBaseBackoffSeconds() {
        return baseBackoffSeconds;
    }

    public void setBaseBackoffSeconds(long baseBackoffSeconds) {
        this.baseBackoffSeconds = baseBackoffSeconds;
    }

    public long getMaxBackoffSeconds() {
        return maxBackoffSeconds;
    }

    public void setMaxBackoffSeconds(long maxBackoffSeconds) {
        this.maxBackoffSeconds = maxBackoffSeconds;
    }
}