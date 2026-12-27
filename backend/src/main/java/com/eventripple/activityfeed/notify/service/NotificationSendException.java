package com.eventripple.activityfeed.notify.service;

public class NotificationSendException extends RuntimeException {

    private final Long retryAfterSeconds;

    public NotificationSendException(String message, Long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public NotificationSendException(String message) {
        this(message, null);
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
