package com.eventripple.activityfeed;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "DB_HOST=service-connection",
        "DB_PORT=0",
        "DB_NAME=service-connection",
        "DB_USER=service-connection",
        "DB_PASSWORD=service-connection",
        "RABBITMQ_HOST=service-connection",
        "RABBITMQ_PORT=0",
        "RABBITMQ_USER=service-connection",
        "RABBITMQ_PASSWORD=service-connection",
        "eventripple.messaging.relay-enabled=false",
        "eventripple.notify.enabled=false",
        "eventripple.maintenance.enabled=false",
        "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
})
@Testcontainers
class SchemaIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void allMigrationsApplyToEmptyDatabase() {
        List<String> versions = Arrays.stream(flyway.info().applied())
                .map(info -> info.getVersion().getVersion())
                .toList();
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");

        List<String> tables = jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                """,
                String.class
        );
        assertThat(tables).contains(
                "activity_event",
                "outbox",
                "feed_item",
                "feed_template",
                "notification_delivery",
                "feed_facet",
                "failed_event",
                "app_user"
        );
    }

    @Test
    void duplicateSourceAndExternalIdIsRejected() {
        insertEvent("billing", "evt-dup-1", "invoice.created", "2026-12-10 10:00:00.000", "RECEIVED");

        assertThatThrownBy(() ->
                insertEvent("billing", "evt-dup-1", "invoice.created", "2026-12-10 10:00:00.000", "RECEIVED"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void externalIdIsCaseSensitiveAndScopedPerSource() {
        insertEvent("billing", "evt_A", "invoice.created", "2026-12-10 10:00:00.000", "RECEIVED");
        insertEvent("billing", "evt_a", "invoice.created", "2026-12-10 10:01:00.000", "RECEIVED");
        insertEvent("crm", "evt_A", "invoice.created", "2026-12-10 10:02:00.000", "RECEIVED");

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM activity_event", Integer.class);
        assertThat(count).isEqualTo(3);
    }

    @Test
    void invalidStatusIsRejectedByCheckConstraint() {
        assertThatThrownBy(() ->
                insertEvent("billing", "evt-bad-status", "invoice.created", "2026-12-10 10:00:00.000", "UNKNOWN"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_activity_event_status");

        insertEvent("billing", "evt-for-notify", "invoice.created", "2026-12-10 10:00:00.000", "RECEIVED");
        Long eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = ? AND external_id = ?",
                Long.class,
                "billing",
                "evt-for-notify"
        );

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO notification_delivery (event_id, message, status) VALUES (?, ?, ?)",
                eventId,
                "Invoice created",
                "INVALID"
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_notification_delivery_status");
    }

    @Test
    void feedItemRowsLandInExpectedPartitions() {
        insertFeedItem(1L, "2026-12-15 12:00:00.000", "user-1");
        insertFeedItem(2L, "2035-06-01 00:00:00.000", "user-2");

        Integer decCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feed_item PARTITION (p2026_12)",
                Integer.class
        );
        Integer futureCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feed_item PARTITION (p_future)",
                Integer.class
        );

        assertThat(decCount).isEqualTo(1);
        assertThat(futureCount).isEqualTo(1);
    }

    @Test
    void explainForOneMonthFilteredByActorIdPrunesToSinglePartitionAndUsesIndex() {
        insertFeedItem(10L, "2026-11-15 09:00:00.000", "user-nov");
        insertFeedItem(11L, "2026-12-05 10:00:00.000", "user-dec");
        insertFeedItem(12L, "2026-12-20 11:00:00.000", "user-other");

        Map<String, Object> plan = jdbcTemplate.queryForMap(
                """
                EXPLAIN SELECT id, occurred_at, rendered_text
                FROM feed_item
                WHERE actor_id = 'user-dec'
                  AND occurred_at >= '2026-12-01 00:00:00.000'
                  AND occurred_at < '2027-01-01 00:00:00.000'
                ORDER BY occurred_at DESC, id DESC
                LIMIT 51
                """
        );

        assertThat(String.valueOf(plan.get("partitions"))).isEqualTo("p2026_12");
        assertThat(String.valueOf(plan.get("possible_keys")))
                .contains("idx_feed_item_actor_id_occurred_id");
    }

    private void insertEvent(String source, String externalId, String type, String occurredAt, String status) {
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, occurred_at, status)
                VALUES (?, ?, ?, ?, ?)
                """,
                source,
                externalId,
                type,
                occurredAt,
                status
        );
    }

    private void insertFeedItem(long eventId, String occurredAt, String actorId) {
        jdbcTemplate.update(
                """
                INSERT INTO feed_item (occurred_at, event_id, source, type, actor, actor_id, subject, rendered_text)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                occurredAt,
                eventId,
                "billing",
                "invoice.created",
                "Asha",
                actorId,
                "INV-1",
                "Asha created invoice INV-1"
        );
    }
}
