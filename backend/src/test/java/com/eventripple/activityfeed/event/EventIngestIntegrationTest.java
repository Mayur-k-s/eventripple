package com.eventripple.activityfeed.event;

import com.eventripple.activityfeed.TestJwtHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.OutboxEntry;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import org.springframework.dao.CannotAcquireLockException;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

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
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class EventIngestIntegrationTest {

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

    @MockitoSpyBean
    private OutboxRepository outboxRepository;

    @MockitoSpyBean
    private ActivityEventRepository activityEventRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void validEventCreatesOneEventAndOneOutboxRowOnBothEndpoints() throws Exception {
        String body1 = """
                {
                  "id": "evt-100",
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T10:00:00.123Z",
                  "actor": "Asha",
                  "actorId": "u-1",
                  "subject": "INV-100",
                  "data": { "amount": 123456789.1234, "currency": "INR" },
                  "ignoredUnknown": "should be ignored"
                }
                """;
        HttpResponse<String> res1 = post("/api/events", body1);
        assertThat(res1.statusCode()).isEqualTo(202);
        JsonNode json1 = jsonMapper.readTree(res1.body());
        assertThat(json1.get("eventId").asLong()).isPositive();
        assertThat(json1.get("status").asString()).isEqualTo("RECEIVED");

        String body2 = """
                {
                  "id": "evt-101",
                  "source": "support",
                  "type": "ticket.status_changed",
                  "occurredAt": "2026-12-25T10:01:00.000Z"
                }
                """;
        HttpResponse<String> res2 = post("/api/events/test", body2);
        assertThat(res2.statusCode()).isEqualTo(202);

        assertThat(count("activity_event")).isEqualTo(2);
        assertThat(count("outbox")).isEqualTo(2);

        String storedData = jdbcTemplate.queryForObject(
                "SELECT data FROM activity_event WHERE external_id = 'evt-100'",
                String.class
        );
        JsonNode parsedData = jsonMapper.readTree(storedData);
        assertThat(parsedData.get("amount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("123456789.1234"));
    }

    @Test
    void occurredAtWithOffsetIsStoredAsUtc() throws Exception {
        String body = """
                {
                  "id": "evt-offset",
                  "source": "billing",
                  "type": "payment.received",
                  "occurredAt": "2026-12-25T15:30:00.456+05:30"
                }
                """;
        HttpResponse<String> res = post("/api/events", body);
        assertThat(res.statusCode()).isEqualTo(202);

        LocalDateTime stored = jdbcTemplate.queryForObject(
                "SELECT occurred_at FROM activity_event WHERE external_id = 'evt-offset'",
                LocalDateTime.class
        );
        assertThat(stored).isNotNull();
        assertThat(stored.toInstant(ZoneOffset.UTC)).isEqualTo(Instant.parse("2026-12-25T10:00:00.456Z"));
    }

    @Test
    void validationRulesReturn400WithStandardErrorShape() throws Exception {
        String futureTime = Instant.now().plus(10, ChronoUnit.MINUTES).toString();
        String[] invalidBodies = new String[]{
                "{\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\"}",
                "{\"source\":\"" + "a".repeat(65) + "\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\"}",
                "{\"source\":\"billing\",\"type\":\"Invalid.Type\",\"occurredAt\":\"2026-12-25T10:00:00Z\"}",
                "{\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00\"}",
                "{\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"" + futureTime + "\"}",
                "{\"id\":\"   \",\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\"}",
                "{\"id\":\"" + "a".repeat(129) + "\",\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\"}",
                "{\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\",\"data\":[1,2]}"
        };

        for (String invalid : invalidBodies) {
            HttpResponse<String> res = post("/api/events", invalid);
            assertThat(res.statusCode()).as("body=%s", invalid).isEqualTo(400);
            assertStandardError(res.body(), 400);
        }
    }

    @Test
    void httpErrorsUseStandardErrorShape() throws Exception {
        // Malformed JSON -> 400
        HttpResponse<String> badJson = post("/api/events", "{not-json");
        assertThat(badJson.statusCode()).isEqualTo(400);
        assertStandardError(badJson.body(), 400);

        // Wrong content type -> 415
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest wrongType = HttpRequest.newBuilder()
                    .uri(URI.create(url("/api/events")))
                    .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                    .header("Content-Type", "text/plain")
                    .POST(HttpRequest.BodyPublishers.ofString("hello"))
                    .build();
            HttpResponse<String> res415 = client.send(wrongType, HttpResponse.BodyHandlers.ofString());
            assertThat(res415.statusCode()).isEqualTo(415);
            assertStandardError(res415.body(), 415);

            // Wrong method -> 405
            HttpRequest wrongMethod = HttpRequest.newBuilder()
                    .uri(URI.create(url("/api/events")))
                    .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                    .GET()
                    .build();
            HttpResponse<String> res405 = client.send(wrongMethod, HttpResponse.BodyHandlers.ofString());
            assertThat(res405.statusCode()).isEqualTo(405);
            assertStandardError(res405.body(), 405);

            // Unknown path -> 404
            HttpRequest unknownPath = HttpRequest.newBuilder()
                    .uri(URI.create(url("/api/does-not-exist")))
                    .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                    .GET()
                    .build();
            HttpResponse<String> res404 = client.send(unknownPath, HttpResponse.BodyHandlers.ofString());
            assertThat(res404.statusCode()).isEqualTo(404);
            assertStandardError(res404.body(), 404);
        }
    }

    @Test
    void bodyOver64KbReturns413ForFixedAndChunkedRequests() throws Exception {
        String largePadding = "x".repeat(70 * 1024);
        String body = "{\"source\":\"billing\",\"type\":\"invoice.created\",\"occurredAt\":\"2026-12-25T10:00:00Z\",\"data\":{\"pad\":\"" + largePadding + "\"}}";

        // Fixed Content-Length
        HttpResponse<String> fixed = post("/api/events", body);
        assertThat(fixed.statusCode()).isEqualTo(413);
        assertStandardError(fixed.body(), 413);

        // Chunked transfer encoding against real server port
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) URI.create(url("/api/events")).toURL().openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setChunkedStreamingMode(1024);
        conn.setRequestProperty("Authorization", "Bearer " + TestJwtHelper.adminToken());
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        int status = conn.getResponseCode();
        assertThat(status).isEqualTo(413);
        try (InputStream is = conn.getErrorStream()) {
            String errBody = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            assertStandardError(errBody, 413);
        }
    }

    @Test
    void twentyParallelIdenticalRequestsCreateSingleEventAndOutboxRow() throws Exception {
        int threads = 20;
        String body = """
                {
                  "id": "evt-race-1",
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T10:00:00Z",
                  "data": { "amount": 50.00 }
                }
                """;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads);
             HttpClient client = HttpClient.newHttpClient()) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create(url("/api/events")))
                            .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build();
                    return client.send(request, HttpResponse.BodyHandlers.ofString());
                }));
            }
            ready.await();
            go.countDown();

            Set<Long> eventIds = futures.stream()
                    .map(f -> {
                        try {
                            HttpResponse<String> r = f.get();
                            assertThat(r.statusCode()).isEqualTo(202);
                            return jsonMapper.readTree(r.body()).get("eventId").asLong();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .collect(Collectors.toSet());

            assertThat(eventIds).hasSize(1);
        }

        assertThat(count("activity_event")).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
    }

    @Test
    void resendWithoutIdDeduplicates() throws Exception {
        String body1 = """
                {
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T10:00:00Z",
                  "data": { "b": 2, "a": 1 }
                }
                """;
        String body2 = """
                {
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T15:30:00+05:30",
                  "data": { "a": 1, "b": 2 }
                }
                """;

        long id1 = jsonMapper.readTree(post("/api/events", body1).body()).get("eventId").asLong();
        long id2 = jsonMapper.readTree(post("/api/events", body2).body()).get("eventId").asLong();

        assertThat(id1).isEqualTo(id2);
        assertThat(count("activity_event")).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
    }

    @Test
    void sequentialDuplicateWithSameIdReturnsExistingEventIdAndKeepsFirstPayload() throws Exception {
        String first = """
                {
                  "id": "evt-seq-1",
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T10:00:00Z",
                  "actor": "Asha",
                  "subject": "INV-SEQ-1"
                }
                """;
        String second = """
                {
                  "id": "evt-seq-1",
                  "source": "billing",
                  "type": "invoice.created",
                  "occurredAt": "2026-12-25T10:00:00Z",
                  "actor": "DifferentActor",
                  "subject": "INV-SEQ-1"
                }
                """;

        HttpResponse<String> r1 = post("/api/events", first);
        HttpResponse<String> r2 = post("/api/events", second);

        assertThat(r1.statusCode()).isEqualTo(202);
        assertThat(r2.statusCode()).isEqualTo(202);
        long id1 = jsonMapper.readTree(r1.body()).get("eventId").asLong();
        long id2 = jsonMapper.readTree(r2.body()).get("eventId").asLong();
        assertThat(id1).isEqualTo(id2);
        assertThat(count("activity_event")).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT actor FROM activity_event WHERE id = ?", String.class, id1))
                .isEqualTo("Asha");
    }

    @Test
    void failedOutboxInsertRollsBackActivityEvent() throws Exception {
        doThrow(new RuntimeException("Simulated outbox failure"))
                .when(outboxRepository).saveAndFlush(any());
        try {
            String body = """
                    {
                      "id": "evt-rollback",
                      "source": "billing",
                      "type": "invoice.created",
                      "occurredAt": "2026-12-25T10:00:00Z"
                    }
                    """;
            HttpResponse<String> res = post("/api/events", body);
            assertThat(res.statusCode()).isEqualTo(500);
            assertStandardError(res.body(), 500);
            assertThat(count("activity_event")).isZero();
            assertThat(count("outbox")).isZero();
        } finally {
            reset(outboxRepository);
        }
    }

    @Test
    void deadlockOnOutboxInsertRetriesOutsideFailedTxAndSucceeds() throws Exception {
        CannotAcquireLockException deadlock = new CannotAcquireLockException(
                "Deadlock found when trying to get lock; try restarting transaction",
                new SQLException("Deadlock found when trying to get lock; try restarting transaction", "40001", 1213)
        );
        AtomicInteger calls = new AtomicInteger();
        doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw deadlock;
            }
            OutboxEntry entry = inv.getArgument(0);
            entityManager.persist(entry);
            entityManager.flush();
            return entry;
        }).when(outboxRepository).saveAndFlush(any());
        try {
            String body = """
                    {
                      "id": "evt-deadlock-retry",
                      "source": "crm",
                      "type": "lead.created",
                      "occurredAt": "2026-12-25T10:00:00Z"
                    }
                    """;
            HttpResponse<String> res = post("/api/events", body);
            assertThat(res.statusCode()).isEqualTo(202);
            assertThat(calls.get()).isEqualTo(2);
            assertThat(count("activity_event")).isEqualTo(1);
            assertThat(count("outbox")).isEqualTo(1);
        } finally {
            reset(outboxRepository);
        }
    }

    @Test
    void deadlockFollowedByDuplicateStillReturns202WithExistingEventId() throws Exception {
        CannotAcquireLockException deadlock = new CannotAcquireLockException(
                "Deadlock found when trying to get lock; try restarting transaction",
                new SQLException("Deadlock found when trying to get lock; try restarting transaction", "40001", 1213)
        );
        AtomicInteger calls = new AtomicInteger();
        // Before attempt 1 writes, commit a winning row in a separate thread/tx, then fail attempt 1 with deadlock 1213.
        doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                java.util.concurrent.CompletableFuture.runAsync(() -> jdbcTemplate.update(
                        """
                        INSERT INTO activity_event (
                            source, external_id, type, occurred_at, data, received_at, status, attempts
                        ) VALUES ('crm', 'evt-deadlock-dup', 'lead.created', '2026-12-25 10:00:00.000', '{}', '2026-12-25 10:00:00.000', 'RECEIVED', 0)
                        """
                )).join();
                throw deadlock;
            }
            ActivityEvent event = inv.getArgument(0);
            try {
                entityManager.persist(event);
                entityManager.flush();
                return event;
            } catch (RuntimeException ex) {
                throw new org.springframework.dao.DataIntegrityViolationException(ex.getMessage(), ex);
            }
        }).when(activityEventRepository).saveAndFlush(any());
        try {
            String body = """
                    {
                      "id": "evt-deadlock-dup",
                      "source": "crm",
                      "type": "lead.created",
                      "occurredAt": "2026-12-25T10:00:00Z"
                    }
                    """;
            HttpResponse<String> res = post("/api/events", body);
            Long winnerId = jdbcTemplate.queryForObject(
                    "SELECT id FROM activity_event WHERE source = 'crm' AND external_id = 'evt-deadlock-dup'",
                    Long.class
            );
            assertThat(res.statusCode()).isEqualTo(202);
            assertThat(jsonMapper.readTree(res.body()).get("eventId").asLong()).isEqualTo(winnerId);
            assertThat(calls.get()).isEqualTo(2);
            assertThat(count("activity_event")).isEqualTo(1);
        } finally {
            reset(activityEventRepository);
        }
    }

    @Test
    void deadlockExhaustedReturns500AndLeavesNoEvent() throws Exception {
        CannotAcquireLockException deadlock = new CannotAcquireLockException(
                "Deadlock found when trying to get lock; try restarting transaction",
                new SQLException("Deadlock found when trying to get lock; try restarting transaction", "40001", 1213)
        );
        doThrow(deadlock).when(outboxRepository).saveAndFlush(any());
        try {
            String body = """
                    {
                      "id": "evt-deadlock-fail",
                      "source": "crm",
                      "type": "lead.created",
                      "occurredAt": "2026-12-25T10:00:00Z"
                    }
                    """;
            HttpResponse<String> res = post("/api/events", body);
            assertThat(res.statusCode()).isEqualTo(500);
            assertStandardError(res.body(), 500);
            verify(outboxRepository, times(3)).saveAndFlush(any());
            assertThat(count("activity_event")).isZero();
            assertThat(count("outbox")).isZero();
        } finally {
            reset(outboxRepository);
        }
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url(path)))
                    .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void assertStandardError(String body, int expectedStatus) {
        JsonNode json = jsonMapper.readTree(body);
        assertThat(json.hasNonNull("timestamp")).isTrue();
        assertThat(json.get("status").asInt()).isEqualTo(expectedStatus);
        assertThat(json.hasNonNull("code")).isTrue();
        assertThat(json.hasNonNull("message")).isTrue();
        assertThat(json.has("fieldErrors")).isTrue();
        assertThat(json.get("fieldErrors").isArray()).isTrue();
    }

    private int count(String table) {
        Integer value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
