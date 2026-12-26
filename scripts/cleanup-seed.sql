-- Removes ONLY seeded rows created by scripts/seed-1m.mjs (external_id LIKE 'seed-v1-%')
-- plus any feed_facet entries no longer referenced by any remaining feed_item.
-- Safe to run on dev databases while keeping original and k6 rows intact.

SET NAMES utf8mb4;
SET time_zone = '+00:00';

DROP PROCEDURE IF EXISTS _cleanup_seed_v1;
DELIMITER $$
CREATE PROCEDURE _cleanup_seed_v1()
BEGIN
    DECLARE v_deleted INT DEFAULT 1;
    DECLARE v_fi_total BIGINT DEFAULT 0;
    DECLARE v_ev_total BIGINT DEFAULT 0;

    -- 1. Delete feed_item rows for seed-v1- events in batches
    WHILE v_deleted > 0 DO
        DELETE fi
        FROM feed_item fi
        INNER JOIN (
            SELECT fi2.occurred_at, fi2.id
            FROM feed_item fi2
            INNER JOIN activity_event e ON e.id = fi2.event_id
            WHERE e.external_id LIKE 'seed-v1-%'
            LIMIT 10000
        ) batch ON batch.occurred_at = fi.occurred_at AND batch.id = fi.id;
        SET v_deleted = ROW_COUNT();
        SET v_fi_total = v_fi_total + v_deleted;
    END WHILE;

    -- 2. Delete activity_event rows for seed-v1- in batches
    SET v_deleted = 1;
    WHILE v_deleted > 0 DO
        DELETE FROM activity_event
        WHERE external_id LIKE 'seed-v1-%'
        LIMIT 10000;
        SET v_deleted = ROW_COUNT();
        SET v_ev_total = v_ev_total + v_deleted;
    END WHILE;

    -- 3. Remove unused feed_facet rows (not referenced by any remaining feed_item)
    DELETE ff FROM feed_facet ff
    WHERE (ff.kind = 'source' AND NOT EXISTS (
              SELECT 1 FROM feed_item fi WHERE fi.source = ff.value LIMIT 1
          ))
       OR (ff.kind = 'type' AND NOT EXISTS (
              SELECT 1 FROM feed_item fi WHERE fi.type = ff.value LIMIT 1
          ))
       OR (ff.kind = 'actor_id' AND NOT EXISTS (
              SELECT 1 FROM feed_item fi WHERE fi.actor_id = ff.value LIMIT 1
          ))
       OR (ff.kind = 'actor' AND NOT EXISTS (
              SELECT 1 FROM feed_item fi WHERE fi.actor_id IS NULL AND fi.actor = ff.value LIMIT 1
          ));

    SELECT v_fi_total AS feed_items_deleted,
           v_ev_total AS activity_events_deleted,
           ROW_COUNT() AS unused_facets_deleted;
END$$
DELIMITER ;

CALL _cleanup_seed_v1();
DROP PROCEDURE IF EXISTS _cleanup_seed_v1;
