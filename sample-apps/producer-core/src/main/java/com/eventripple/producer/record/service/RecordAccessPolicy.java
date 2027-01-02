package com.eventripple.producer.record.service;

/**
 * Optional policy hook allowing an individual producer app (for example, HR)
 * to restrict direct access to the generic {@code /api/records} and {@code /api/outbox} endpoints.
 */
public interface RecordAccessPolicy {

    default void checkWriteAllowed(String type) {
    }

    default void checkReadAllowed() {
    }

    default void checkOutboxReadAllowed() {
    }

    class RecordAccessDeniedException extends RuntimeException {
        public RecordAccessDeniedException(String message) {
            super(message);
        }
    }
}
