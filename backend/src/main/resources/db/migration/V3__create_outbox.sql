CREATE TABLE outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    published_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    KEY idx_outbox_published_id (published_at, id),
    CONSTRAINT fk_outbox_event FOREIGN KEY (event_id) REFERENCES activity_event (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
