package com.eventripple.activityfeed.failedevent;

import com.eventripple.activityfeed.TestJwtHelper;
import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.messaging.EventAttemptService;
import com.eventripple.activityfeed.messaging.OutboxRelay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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
                "eventripple.messaging.retry-delays-ms=100,200,300",
                "eventripple.messaging.max-attempts=4",
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class FailedEventIntegrationTest {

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
    private EventAttemptService eventAttemptService;

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void cleanDb() {
        jdbcTemplate.update("DELETE FROM failed_event");
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void exhaustedRetriesCreatesOneFailedEventRowAndReplaySucceedsEndToEnd() throws Exception {
        long eventId = insertEvent("billing", "evt-retry-exhaust", "invoice.created");
        for (int i = 0; i < 4; i++) {
            eventAttemptService.recordFailure(eventId, new IllegalStateException("Temporary failure #" + (i + 1)));
        }

        assertThat(eventStatus(eventId)).isEqualTo("FAILED");
        List<Map<String, Object>> failedRows = jdbcTemplate.queryForList(
                "SELECT id, event_id, source, external_id, reason, status, replayed_at FROM failed_event WHERE event_id = ?",
                eventId
        );
        assertThat(failedRows).hasSize(1);
        long failedEventId = ((Number) failedRows.get(0).get("id")).longValue();
        assertThat(failedRows.get(0).get("source")).isEqualTo("billing");
        assertThat(failedRows.get(0).get("external_id")).isEqualTo("evt-retry-exhaust");
        assertThat(failedRows.get(0).get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(failedRows.get(0).get("reason"))).contains("Temporary failure #4");

        // List endpoint is ADMIN only (403 for member), omits payload, and supports status filter.
        assertThat(sendGet("/api/failed-events?status=FAILED&page=0&size=20", TestJwtHelper.userToken()).statusCode()).isEqualTo(403);
        HttpResponse<String> listRes = sendGet("/api/failed-events?status=FAILED&page=0&size=20", TestJwtHelper.adminToken());
        assertThat(listRes.statusCode()).isEqualTo(200);
        JsonNode listBody = jsonMapper.readTree(listRes.body());
        assertThat(listBody.get("items")).hasSize(1);
        assertThat(listBody.get("items").get(0).has("payload")).isFalse();
        assertThat(listBody.get("items").get(0).get("attempts").asInt()).isEqualTo(4);

        // Security rules: 401 unauth, 403 user, 403 service, 202 admin.
        assertThat(sendPost("/api/failed-events/" + failedEventId + "/replay", null).statusCode()).isEqualTo(401);
        assertThat(sendPost("/api/failed-events/" + failedEventId + "/replay", TestJwtHelper.userToken()).statusCode()).isEqualTo(403);
        assertThat(sendPost("/api/failed-events/" + failedEventId + "/replay", TestJwtHelper.serviceToken("billing")).statusCode()).isEqualTo(403);

        HttpResponse<String> replayRes = sendPost("/api/failed-events/" + failedEventId + "/replay", TestJwtHelper.adminToken());
        assertThat(replayRes.statusCode()).isEqualTo(202);
        assertThat(jsonMapper.readTree(replayRes.body()).get("status").asString()).isEqualTo("REPLAYED");
        assertThat(eventStatus(eventId)).isEqualTo("RECEIVED");
        assertThat(outboxCount(eventId)).isEqualTo(1);

        // Relay + worker process the replayed event end-to-end.
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(eventStatus(eventId)).isEqualTo("PROCESSED");
            Integer feedCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM feed_item WHERE event_id = ?", Integer.class, eventId);
            assertThat(feedCount).isEqualTo(1);
        });
        assertThat(failedEventStatus(failedEventId)).isEqualTo("REPLAYED");
    }

    @Test
    void replayedEventThatFailsAgainUpdatesExistingRowBackToFailed() throws Exception {
        long eventId = insertEvent("crm", "evt-refail", "deal.won");
        for (int i = 0; i < 4; i++) {
            eventAttemptService.recordFailure(eventId, new RuntimeException("First failure"));
        }
        long failedEventId = jdbcTemplate.queryForObject(
                "SELECT id FROM failed_event WHERE event_id = ?", Long.class, eventId);

        assertThat(sendPost("/api/failed-events/" + failedEventId + "/replay", TestJwtHelper.adminToken()).statusCode())
                .isEqualTo(202);
        assertThat(failedEventStatus(failedEventId)).isEqualTo("REPLAYED");

        // Fail 4 times again -> same row updates back to FAILED, still only 1 row.
        for (int i = 0; i < 4; i++) {
            eventAttemptService.recordFailure(eventId, new RuntimeException("Second failure"));
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, status, reason, replayed_at FROM failed_event WHERE event_id = ?", eventId);
        assertThat(rows).hasSize(1);
        assertThat(((Number) rows.get(0).get("id")).longValue()).isEqualTo(failedEventId);
        assertThat(rows.get(0).get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(rows.get(0).get("reason"))).contains("Second failure");
        assertThat(rows.get(0).get("replayed_at")).isNull();
    }

    @Test
    void doubleClickConcurrentReplayEnqueuesOnlyOnce() throws Exception {
        long eventId = insertEvent("support", "evt-double-replay", "ticket.resolved");
        for (int i = 0; i < 4; i++) {
            eventAttemptService.recordFailure(eventId, new RuntimeException("Boom"));
        }
        long failedEventId = jdbcTemplate.queryForObject(
                "SELECT id FROM failed_event WHERE event_id = ?", Long.class, eventId);
        String adminToken = TestJwtHelper.adminToken();

        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return sendPost("/api/failed-events/" + failedEventId + "/replay", adminToken).statusCode();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return sendPost("/api/failed-events/" + failedEventId + "/replay", adminToken).statusCode();
            });
            start.countDown();
            List<Integer> statuses = List.of(f1.get(), f2.get());
            assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        }
        assertThat(outboxCount(eventId)).isEqualTo(1);
    }

    @Test
    void deliveryLimitDeadLetterAndBrokenMessageRecordFailedEvents() throws Exception {
        // 1. Valid event dead-lettered directly to DLQ (simulating delivery-limit exhaustion).
        long eventId = insertEvent("billing", "evt-dl-limit", "invoice.paid");
        Message validDlq = MessageBuilder
                .withBody(Long.toString(eventId).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
                .build();
        rabbitTemplate.send(RabbitConfig.DLX_EXCHANGE, RabbitConfig.DLQ_ROUTING_KEY, validDlq);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(eventStatus(eventId)).isEqualTo("FAILED");
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM failed_event WHERE event_id = ? AND status = 'FAILED'",
                    Integer.class, eventId);
            assertThat(count).isEqualTo(1);
        });

        // 2. Broken/unparseable message -> stored with event_id = NULL and raw payload, replay returns 409.
        String brokenPayload = "{not-a-valid-event-id-" + System.nanoTime();
        Message brokenDlq = MessageBuilder
                .withBody(brokenPayload.getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN)
                .build();
        rabbitTemplate.send(RabbitConfig.DLX_EXCHANGE, RabbitConfig.DLQ_ROUTING_KEY, brokenDlq);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM failed_event WHERE event_id IS NULL AND payload = ?",
                    Integer.class, brokenPayload);
            assertThat(count).isEqualTo(1);
        });

        long brokenId = jdbcTemplate.queryForObject(
                "SELECT id FROM failed_event WHERE event_id IS NULL AND payload = ?", Long.class, brokenPayload);
        HttpResponse<String> replayBroken = sendPost("/api/failed-events/" + brokenId + "/replay", TestJwtHelper.adminToken());
        assertThat(replayBroken.statusCode()).isEqualTo(409);

        // Confirm broken message payload is NOT exposed and attempts is null in GET /api/failed-events.
        HttpResponse<String> listRes = sendGet("/api/failed-events?page=0&size=20", TestJwtHelper.adminToken());
        assertThat(listRes.statusCode()).isEqualTo(200);
        assertThat(listRes.body()).doesNotContain(brokenPayload);
        JsonNode brokenItem = jsonMapper.readTree(listRes.body()).get("items").valueStream()
                .filter(n -> n.get("id").asLong() == brokenId)
                .findFirst()
                .orElseThrow();
        assertThat(brokenItem.get("attempts").isNull()).isTrue();
    }

    private long insertEvent(String source, String externalId, String type) {
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, actor, subject, occurred_at)
                VALUES (?, ?, ?, 'Asha', 'SUB-1', '2026-12-26 10:00:00.000')
                """,
                source, externalId, type
        );
        return jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = ? AND external_id = ?",
                Long.class, source, externalId
        );
    }

    private String eventStatus(long eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM activity_event WHERE id = ?", String.class, eventId);
    }

    private String failedEventStatus(long failedEventId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM failed_event WHERE id = ?", String.class, failedEventId);
    }

    private int outboxCount(long eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE event_id = ?", Integer.class, eventId);
        return count == null ? 0 : count;
    }

    private HttpResponse<String> sendGet(String path, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .GET();
            if (token != null) {
                b.header("Authorization", "Bearer " + token);
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> sendPost(String path, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .POST(HttpRequest.BodyPublishers.noBody());
            if (token != null) {
                b.header("Authorization", "Bearer " + token);
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
