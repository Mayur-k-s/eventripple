CREATE TABLE feed_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    occurred_at DATETIME(3) NOT NULL,
    event_id BIGINT NOT NULL,
    source VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    type VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    actor VARCHAR(128) NULL,
    actor_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    subject VARCHAR(255) NULL,
    rendered_text VARCHAR(1000) NOT NULL,
    icon VARCHAR(32) NULL,
    notable BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    PRIMARY KEY (occurred_at, id),
    UNIQUE KEY uq_feed_item_event_occurred (event_id, occurred_at),
    KEY idx_feed_item_id (id),
    KEY idx_feed_item_type_occurred_id (type, occurred_at, id),
    KEY idx_feed_item_source_occurred_id (source, occurred_at, id),
    KEY idx_feed_item_actor_occurred_id (actor, occurred_at, id),
    KEY idx_feed_item_actor_id_occurred_id (actor_id, occurred_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
PARTITION BY RANGE COLUMNS (occurred_at) (
    PARTITION p2026_09 VALUES LESS THAN ('2026-10-01 00:00:00.000'),
    PARTITION p2026_10 VALUES LESS THAN ('2026-11-01 00:00:00.000'),
    PARTITION p2026_11 VALUES LESS THAN ('2026-12-01 00:00:00.000'),
    PARTITION p2026_12 VALUES LESS THAN ('2027-01-01 00:00:00.000'),
    PARTITION p2027_01 VALUES LESS THAN ('2027-02-01 00:00:00.000'),
    PARTITION p2027_02 VALUES LESS THAN ('2027-03-01 00:00:00.000'),
    PARTITION p_future VALUES LESS THAN (MAXVALUE)
);
