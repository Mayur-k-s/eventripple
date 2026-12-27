package com.eventripple.activityfeed;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.maintenance.OutboxCleanupJob;
import com.eventripple.activityfeed.maintenance.PartitionMaintenanceJob;
import com.eventripple.activityfeed.messaging.ConfirmedRabbitPublisher;
import com.eventripple.activityfeed.messaging.UnprocessedEventSweeper;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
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
                "eventripple.messaging.dlq-consumer-enabled=true",
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "eventripple.maintenance.outbox-cleanup-batch-size=2",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class Phase4ReliabilityIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @MockitoSpyBean
    private AmqpAdmin amqpAdmin;

    @Autowired
    private ConfirmedRabbitPublisher publisher;

    @Autowired
    private UnprocessedEventSweeper sweeper;

    @Autowired
    private PartitionMaintenanceJob partitionMaintenanceJob;

    @Autowired
    private OutboxCleanupJob outboxCleanupJob;

    @Autowired
    private EventRippleMetrics metrics;

    @Autowired
    @Qualifier("eventsWorkQueue")
    private Queue workQueue;

    @Autowired
    @Qualifier("retryQueue1")
    private Queue retryQueue1;

    @Autowired
    @Qualifier("dlqQueue")
    private Queue dlqQueue;

    @Autowired
    @Qualifier("dlqParkingQueue")
    private Queue dlqParkingQueue;

    @BeforeEach
    void cleanState() {
        reset(amqpAdmin);
        jdbcTemplate.update("DELETE FROM failed_event");
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
        while (rabbitTemplate.receive(RabbitConfig.DLQ_PARKING_QUEUE) != null) {
            // Drain parking queue.
        }
    }

    @Test
    void quorumQueuesHaveExpectedArgumentsIncludingUnlimitedDlqDeliveryLimit() {
        assertThat(workQueue.getArguments())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-delivery-limit", 5)
                .containsEntry("x-dead-letter-strategy", "at-least-once")
                .containsEntry("x-overflow", "reject-publish");

        assertThat(retryQueue1.getArguments())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-dead-letter-strategy", "at-least-once")
                .containsEntry("x-overflow", "reject-publish");

        assertThat(dlqQueue.getArguments())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-delivery-limit", -1);

        assertThat(dlqParkingQueue.getArguments())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-delivery-limit", -1);

        // Confirmed declared live on RabbitMQ broker
        assertThat(amqpAdmin.getQueueInfo(RabbitConfig.EVENTS_WORK_QUEUE)).isNotNull();
        assertThat(amqpAdmin.getQueueInfo(RabbitConfig.DLQ_QUEUE)).isNotNull();
        assertThat(amqpAdmin.getQueueInfo(RabbitConfig.DLQ_PARKING_QUEUE)).isNotNull();
        assertThat(amqpAdmin.getQueueInfo(RabbitConfig.DLQ_RETRY_QUEUE)).isNotNull();
    }

    @Test
    void dlqConsumerMarksValidEventFailedAndPreservesBothValidAndBrokenMessages() {
        long eventId = insertEvent("billing", "evt-dlq-limit", "RECEIVED", Instant.now().minusSeconds(60));

        assertThat(publisher.publishAndConfirm(
                RabbitConfig.DLX_EXCHANGE, RabbitConfig.DLQ_ROUTING_KEY, eventId)).isTrue();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM activity_event WHERE id = ?", String.class, eventId);
            assertThat(status).isEqualTo("FAILED");
        });

        Message parkedValid = rabbitTemplate.receive(RabbitConfig.DLQ_PARKING_QUEUE, 5000);
        assertThat(parkedValid).isNotNull();
        assertThat(new String(parkedValid.getBody(), StandardCharsets.UTF_8)).isEqualTo(Long.toString(eventId));

        // Broken non-numeric message preserved intact for inspection
        Message broken = MessageBuilder.withBody("{corrupt".getBytes(StandardCharsets.UTF_8))
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        rabbitTemplate.send(RabbitConfig.DLX_EXCHANGE, RabbitConfig.DLQ_ROUTING_KEY, broken);

        Message parkedBroken = rabbitTemplate.receive(RabbitConfig.DLQ_PARKING_QUEUE, 5000);
        assertThat(parkedBroken).isNotNull();
        assertThat(new String(parkedBroken.getBody(), StandardCharsets.UTF_8)).isEqualTo("{corrupt");
    }

    @Test
    void sweeperRespectsBacklogUnpublishedAndRecentOutboxAndRecoversStuckEvents() {
        Instant old = Instant.now().minus(Duration.ofMinutes(15));
        Instant recent = Instant.now().minus(Duration.ofMinutes(1));

        long stuck = insertEvent("billing", "evt-stuck", "RECEIVED", old);
        insertOutbox(stuck, old, old);

        long hasUnpublished = insertEvent("billing", "evt-unpub", "RECEIVED", old);
        insertOutbox(hasUnpublished, old, null);

        long recentlyRequeued = insertEvent("billing", "evt-recent-ob", "RECEIVED", old);
        insertOutbox(recentlyRequeued, recent, recent);

        // Backlog present -> sweeper does nothing
        doReturn(new QueueInformation(RabbitConfig.EVENTS_WORK_QUEUE, 3, 1))
                .when(amqpAdmin).getQueueInfo(RabbitConfig.EVENTS_WORK_QUEUE);
        assertThat(sweeper.sweepOnce()).isZero();

        // Backlog empty -> recovers only `stuck`
        reset(amqpAdmin);
        assertThat(sweeper.sweepOnce()).isEqualTo(1);
        assertThat(outboxCount(stuck)).isEqualTo(2);
        assertThat(outboxCount(hasUnpublished)).isEqualTo(1);
        assertThat(outboxCount(recentlyRequeued)).isEqualTo(1);

        // Running again right away must NOT re-queue `stuck` again
        assertThat(sweeper.sweepOnce()).isZero();
        assertThat(outboxCount(stuck)).isEqualTo(2);
    }

    @Test
    void partitionMaintenanceIsIdempotentAcrossConcurrentCalls() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return partitionMaintenanceJob.ensureFuturePartitions();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return partitionMaintenanceJob.ensureFuturePartitions();
            });
            start.countDown();
            f1.get();
            f2.get();
        }

        // Second sequential pass creates 0 (idempotent)
        assertThat(partitionMaintenanceJob.ensureFuturePartitions()).isZero();

        String nextMonthPartition = YearMonth.now(ZoneOffset.UTC)
                .plusMonths(3)
                .format(DateTimeFormatter.ofPattern("'p'yyyy_MM"));
        List<String> partitions = jdbcTemplate.queryForList(
                """
                SELECT PARTITION_NAME FROM information_schema.PARTITIONS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'feed_item' AND PARTITION_NAME IS NOT NULL
                """,
                String.class
        );
        assertThat(partitions).contains(nextMonthPartition, "p_future");
    }

    @Test
    void outboxCleanupDeletesOnlyPublishedRowsOlderThanSevenDaysInBatches() {
        Instant old = Instant.now().minus(Duration.ofDays(10));
        Instant recent = Instant.now().minus(Duration.ofDays(2));

        long e = insertEvent("billing", "evt-cleanup", "PROCESSED", old);
        insertOutbox(e, old, old);
        insertOutbox(e, old, old);
        insertOutbox(e, old, old);
        insertOutbox(e, recent, recent);
        insertOutbox(e, old, null);

        int deleted = outboxCleanupJob.cleanupOldPublishedRows();
        assertThat(deleted).isEqualTo(3);
        assertThat(outboxCount(e)).isEqualTo(2);
    }

    @Test
    void metricsEndpointIsAdminOnlyAndExposesCustomMetrics() throws Exception {
        long e = insertEvent("billing", "evt-metric", "RECEIVED", Instant.now().minusSeconds(30));
        insertOutbox(e, Instant.now().minusSeconds(30), null);

        assertThat(metrics.outboxBacklog()).isEqualTo(1L);
        assertThat(metrics.outboxOldestPendingAgeSeconds()).isGreaterThanOrEqualTo(20L);

        try (HttpClient client = HttpClient.newHttpClient()) {
            // Unauthenticated -> 401
            assertThat(get(client, "/actuator/metrics", null).statusCode()).isEqualTo(401);
            // USER -> 403
            assertThat(get(client, "/actuator/metrics", TestJwtHelper.userToken()).statusCode()).isEqualTo(403);
            // ADMIN -> 200 and lists custom metrics
            HttpResponse<String> adminRes = get(client, "/actuator/metrics", TestJwtHelper.adminToken());
            assertThat(adminRes.statusCode()).isEqualTo(200);
            assertThat(adminRes.body())
                    .contains("eventripple.queue.depth")
                    .contains("eventripple.dlq.count")
                    .contains("eventripple.outbox.backlog")
                    .contains("eventripple.outbox.oldest.age.seconds")
                    .contains("eventripple.processing.failures");
        }
    }

    private long insertEvent(String source, String externalId, String status, Instant receivedAt) {
        LocalDateTime ts = LocalDateTime.ofInstant(receivedAt, ZoneOffset.UTC);
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, occurred_at, received_at, status)
                VALUES (?, ?, 'invoice.created', ?, ?, ?)
                """,
                source, externalId, ts, ts, status
        );
        return jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = ? AND external_id = ?",
                Long.class, source, externalId
        );
    }

    private void insertOutbox(long eventId, Instant createdAt, Instant publishedAt) {
        jdbcTemplate.update(
                "INSERT INTO outbox (event_id, created_at, published_at) VALUES (?, ?, ?)",
                eventId,
                LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC),
                publishedAt == null ? null : LocalDateTime.ofInstant(publishedAt, ZoneOffset.UTC)
        );
    }

    private int outboxCount(long eventId) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE event_id = ?", Integer.class, eventId);
        return value == null ? 0 : value;
    }

    private HttpResponse<String> get(HttpClient client, String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path)).GET();
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
