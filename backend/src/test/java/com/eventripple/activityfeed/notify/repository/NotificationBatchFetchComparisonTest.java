package com.eventripple.activityfeed.notify.repository;

import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Demonstrates Hibernate batch fetching (test-only property, not enabled in production)
 * on the same lazy query that triggered 11 statements in {@link NotificationNPlusOneComparisonTest}.
 */
@SpringBootTest(
        properties = {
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
                "spring.jpa.properties.hibernate.generate_statistics=true",
                "spring.jpa.properties.hibernate.default_batch_fetch_size=4",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class NotificationBatchFetchComparisonTest {

    private static final int ROW_COUNT = 10;

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    private TransactionTemplate readTx;

    @BeforeEach
    void seedTenDeliveries() {
        readTx = new TransactionTemplate(transactionManager);
        readTx.setReadOnly(true);

        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM activity_event");

        LocalDateTime nowUtc = LocalDateTime.ofInstant(Instant.parse("2026-12-26T10:00:00Z"), ZoneOffset.UTC);
        for (int i = 1; i <= ROW_COUNT; i++) {
            jdbcTemplate.update(
                    """
                    INSERT INTO activity_event (source, external_id, type, actor, subject, occurred_at)
                    VALUES ('billing', ?, 'invoice.paid', 'Asha', ?, ?)
                    """,
                    "evt-n1-batch-" + i, "INV-" + i, nowUtc
            );
            Long eventId = jdbcTemplate.queryForObject(
                    "SELECT id FROM activity_event WHERE source = 'billing' AND external_id = ?",
                    Long.class, "evt-n1-batch-" + i
            );
            jdbcTemplate.update(
                    """
                    INSERT INTO notification_delivery (event_id, message, status, attempts, next_attempt_at)
                    VALUES (?, ?, 'PENDING', 0, ?)
                    """,
                    eventId, "Paid INV-" + i, nowUtc
            );
        }
    }

    @Test
    void batchFetchingReducesNPlusOneToChunkedInQueries() {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        readTx.executeWithoutResult(status -> {
            List<NotificationDelivery> rows = entityManager
                    .createQuery("SELECT nd FROM NotificationDelivery nd ORDER BY nd.id DESC", NotificationDelivery.class)
                    .getResultList();
            assertThat(rows).hasSize(ROW_COUNT);
            // With default_batch_fetch_size=4, 10 lazy events load in ceil(10/4) = 3 IN(...) queries.
            rows.forEach(nd -> assertThat(nd.getEvent().getSource()).isEqualTo("billing"));
        });

        long statements = stats.getPrepareStatementCount();
        System.out.println("[N+1 comparison] Batch fetching (batch_size=4, test only), 10 rows: " + statements + " SQL statements (1 + ceil(10/4))");
        assertThat(statements).isEqualTo(4L);
    }
}
