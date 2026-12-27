package com.eventripple.producer.outbox.entity;

public enum OutboxStatus {
    PENDING,
    SENT,
    FAILED
}