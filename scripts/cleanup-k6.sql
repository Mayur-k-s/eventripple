-- Removes ONLY k6 benchmark rows (external_id LIKE 'k6-v1-%'):
--   notification_delivery, outbox, feed_item, activity_event, and unused feed_facet rows.
-- IMPORTANT: Run ONLY AFTER RabbitMQ queues and the outbox have completely drained!
-- This script aborts automatically if any k6-v1- outbox row is still unpublished
-- or any k6-v1- activity_event is still in status 'RECEIVED'.

SET NAMES utf8mb4;
SET time_zone = '+00:00';

DROP PROCEDURE IF EXISTS _cleanup_k6_v1;
DELIMITER $$
CREATE PROCEDURE _cleanup_k6_v1()
BEGIN
    DECLARE v_pending_outbox BIGINT DEFAULT 0;
    DECLARE v_pending_events BIGINT DEFAULT 0;
    DECLARE v_deleted INT DEFAULT 1;
    DECLARE v_nd_total BIGINT DEFAULT 0;
    DECLARE v_ob_total BIGINT DEFAULT 0;
    DECLARE v_fi_total BIGINT DEFAULT 0;
    DECLARE v_ev_total BIGINT DEFAULT 0;

    SELECT COUNT(*) INTO v_pending_outbox
    FROM outbox o
    INNER JOIN activity_event e ON e.id = o.event_id
    WHERE e.external_id LIKE 'k6-v1-%'
      AND o.published_at IS NULL;

    SELECT COUNT(*) INTO v_pending_events
    FROM activity_event
    WHERE external_id LIKE 'k6-v1-%'
      AND status = 'RECEIVED';

    IF v_pending_outbox > 0 OR v_pending_events > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Aborting k6 cleanup: unpublished outbox rows or RECEIVED events still remain for k6-v1-%';
    END IF;

    -- 1. Delete notification_delivery rows for k6-v1-
    SET v_deleted = 1;
    WHILE v_deleted > 0 DO
        DELETE nd
        FROM notification_delivery nd
        INNER JOIN (
            SELECT nd2.id
            FROM notification_delivery nd2
            INNER JOIN activity_event e ON e.id = nd2.event_id
            WHERE e.external_id LIKE 'k6-v1-%'
            LIMIT 10000
        ) batch ON batch.id = nd.id;
        SET v_deleted = ROW_COUNT();
        SET v_nd_total = v_nd_total + v_deleted;
    END WHILE;

    -- 2. Delete outbox rows for k6-v1-
    SET v_deleted = 1;
    WHILE v_deleted > 0 DO
        DELETE o
        FROM outbox o
        INNER JOIN (
            SELECT o2.id
            FROM outbox o2
            INNER JOIN activity_event e ON e.id = o2.event_id
            WHERE e.external_id LIKE 'k6-v1-%'
            LIMIT 10000
        ) batch ON batch.id = o.id;
        SET v_deleted = ROW_COUNT();
        SET v_ob_total = v_ob_total + v_deleted;
    END WHILE;

    -- 3. Delete feed_item rows for k6-v1-
    SET v_deleted = 1;
    WHILE v_deleted > 0 DO
        DELETE fi
        FROM feed_item fi
        INNER JOIN (
            SELECT fi2.occurred_at, fi2.id
            FROM feed_item fi2
            INNER JOIN activity_event e ON e.id = fi2.event_id
            WHERE e.external_id LIKE 'k6-v1-%'
            LIMIT 10000
        ) batch ON batch.occurred_at = fi.occurred_at AND batch.id = fi.id;
        SET v_deleted = ROW_COUNT();
        SET v_fi_total = v_fi_total + v_deleted;
    END WHILE;

    -- 4. Delete activity_event rows for k6-v1-
    SET v_deleted = 1;
    WHILE v_deleted > 0 DO
        DELETE FROM activity_event
        WHERE external_id LIKE 'k6-v1-%'
        LIMIT 10000;
        SET v_deleted = ROW_COUNT();
        SET v_ev_total = v_ev_total + v_deleted;
    END WHILE;

    -- 5. Remove unused feed_facet rows (not referenced by any remaining feed_item)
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

    SELECT v_nd_total AS notification_deliveries_deleted,
           v_ob_total AS outbox_rows_deleted,
           v_fi_total AS feed_items_deleted,
           v_ev_total AS activity_events_deleted,
           ROW_COUNT() AS unused_facets_deleted;
END$$
DELIMITER ;

CALL _cleanup_k6_v1();
DROP PROCEDURE IF EXISTS _cleanup_k6_v1;
