CREATE TABLE activity_event (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    external_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    type VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    actor VARCHAR(128) NULL,
    actor_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    subject VARCHAR(255) NULL,
    occurred_at DATETIME(3) NOT NULL,
    data JSON NULL,
    received_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
    attempts INT NOT NULL DEFAULT 0,
    failure_reason VARCHAR(1000) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_activity_event_source_external_id (source, external_id),
    KEY idx_activity_event_status_received_at (status, received_at),
    CONSTRAINT chk_activity_event_status CHECK (status IN ('RECEIVED', 'PROCESSED', 'FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
