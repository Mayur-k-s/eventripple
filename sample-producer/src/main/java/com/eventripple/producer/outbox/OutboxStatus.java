package com.eventripple.producer.outbox;

public enum OutboxStatus {
    PENDING,
    SENT,
    FAILED
}