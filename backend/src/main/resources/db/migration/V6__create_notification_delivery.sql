CREATE TABLE notification_delivery (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    message VARCHAR(1000) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    last_error VARCHAR(1000) NULL,
    sent_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_notification_delivery_event_id (event_id),
    KEY idx_notification_delivery_status_next_attempt (status, next_attempt_at),
    CONSTRAINT fk_notification_delivery_event FOREIGN KEY (event_id) REFERENCES activity_event (id),
    CONSTRAINT chk_notification_delivery_status CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
