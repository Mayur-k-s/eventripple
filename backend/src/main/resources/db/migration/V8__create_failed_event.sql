CREATE TABLE failed_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NULL,
    source VARCHAR(64) COLLATE utf8mb4_0900_bin NULL,
    external_id VARCHAR(128) COLLATE utf8mb4_0900_bin NULL,
    payload TEXT NULL,
    reason VARCHAR(1000) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'FAILED',
    failed_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    replayed_at DATETIME(3) NULL,
    CONSTRAINT fk_failed_event_activity_event
        FOREIGN KEY (event_id) REFERENCES activity_event (id),
    CONSTRAINT uq_failed_event_event_id UNIQUE (event_id),
    CONSTRAINT chk_failed_event_status CHECK (status IN ('FAILED', 'REPLAYED')),
    INDEX idx_failed_event_status_failed_at (status, failed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
