package com.eventripple.activityfeed.feed.stream;

import com.eventripple.activityfeed.ActivityFeedApplication;
import com.eventripple.activityfeed.TestJwtHelper;
import com.eventripple.activityfeed.messaging.EventRenderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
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
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "eventripple.sse.heartbeat-interval-ms=300",
                "eventripple.sse.max-connections=3",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class FeedStreamIntegrationTest {

    private static final String JWT_SECRET = "test-jwt-secret-that-is-at-least-32-bytes-long!";
    private static final int FIXED_RABBIT_PORT = findFreePort();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management") {
        {
            addFixedExposedPort(FIXED_RABBIT_PORT, 5672);
        }
    };

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRenderService eventRenderService;

    @Autowired
    private FeedStreamRegistry streamRegistry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private RabbitTemplate rabbitTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void enforcesHeaderAuthAndRejectsUrlTokenParamsAndSetsSseHeaders() throws Exception {
        String token = TestJwtHelper.userToken();

        // Missing token -> 401
        HttpResponse<String> missing = get("/api/feed/stream", null);
        assertThat(missing.statusCode()).isEqualTo(401);
        assertStandardError(missing.body(), 401);

        // Token in URL without header -> 401
        HttpResponse<String> urlOnly = get("/api/feed/stream?token=" + token, null);
        assertThat(urlOnly.statusCode()).isEqualTo(401);
        assertStandardError(urlOnly.body(), 401);

        // Token in URL with valid header -> 400
        HttpResponse<String> urlWithHeader = get("/api/feed/stream?token=" + token, token);
        assertThat(urlWithHeader.statusCode()).isEqualTo(400);
        assertStandardError(urlWithHeader.body(), 400);

        HttpResponse<String> accessTokenWithHeader = get("/api/feed/stream?access_token=" + token, token);
        assertThat(accessTokenWithHeader.statusCode()).isEqualTo(400);
        assertStandardError(accessTokenWithHeader.body(), 400);

        // Valid header -> 200 with SSE headers
        try (SseTestClient client = SseTestClient.connect(port, token)) {
            assertThat(client.response.statusCode())
                    .as("SSE headers=%s lines=%s", client.response.headers().map(), client.lines)
                    .isEqualTo(200);
            assertThat(client.response.headers().firstValue("Content-Type").orElse(""))
                    .contains("text/event-stream");
            assertThat(client.response.headers().firstValue("Cache-Control").orElse(""))
                    .contains("no-cache");
            assertThat(client.response.headers().firstValue("X-Accel-Buffering").orElse(""))
                    .isEqualTo("no");
            assertThat(client.awaitLine(line -> line.contains(":heartbeat") || line.contains(": heartbeat"), 5)).isTrue();
        }
    }

    @Test
    void returns503WithApiErrorWhenMaxConnectionsReached() throws Exception {
        String token = TestJwtHelper.userToken();
        try (SseTestClient c1 = SseTestClient.connect(port, token);
             SseTestClient c2 = SseTestClient.connect(port, token);
             SseTestClient c3 = SseTestClient.connect(port, token)) {
            assertThat(c1.response.statusCode()).as("c1 lines=%s", c1.lines).isEqualTo(200);
            assertThat(c2.response.statusCode()).as("c2 lines=%s", c2.lines).isEqualTo(200);
            assertThat(c3.response.statusCode()).as("c3 lines=%s", c3.lines).isEqualTo(200);
            assertThat(awaitCondition(() -> streamRegistry.activeConnections() == 3, 5)).isTrue();

            HttpResponse<String> fourth = get("/api/feed/stream", token);
            assertThat(fourth.statusCode()).isEqualTo(503);
            assertStandardError(fourth.body(), 503);
        }
        assertThat(awaitCondition(() -> streamRegistry.activeConnections() == 0, 5)).isTrue();
    }

    @Test
    void twoInstancesBothReceiveLiveEventAndNoPushOccursOnRollback() throws Exception {
        String token = TestJwtHelper.userToken();
        try (ConfigurableApplicationContext secondApp = startSecondInstance()) {
            int secondPort = ((WebServerApplicationContext) secondApp).getWebServer().getPort();

            try (SseTestClient client1 = SseTestClient.connect(port, token);
                 SseTestClient client2 = SseTestClient.connect(secondPort, token)) {
                assertThat(client1.awaitLine(l -> l.contains("connected"), 5)).isTrue();
                assertThat(client2.awaitLine(l -> l.contains("connected"), 5)).isTrue();

                // 1. Rollback must NOT push anything.
                long rollbackEventId = insertEvent("billing", "evt-sse-rollback", "invoice.created", "RB-1");
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.executeWithoutResult(status -> {
                    eventRenderService.process(rollbackEventId);
                    status.setRollbackOnly();
                });

                // 2. Commit a real event right after -> both instances receive ONLY evt-sse-live.
                long liveEventId = insertEvent("crm", "evt-sse-live", "deal.won", "DEAL-99");
                eventRenderService.process(liveEventId);

                assertThat(client1.awaitLine(l -> l.contains("DEAL-99"), 10)).isTrue();
                assertThat(client2.awaitLine(l -> l.contains("DEAL-99"), 10)).isTrue();

                assertThat(client1.lines).noneMatch(l -> l.contains("RB-1"));
                assertThat(client2.lines).noneMatch(l -> l.contains("RB-1"));
            }
        }
    }

    @Test
    void failedFanoutPublishDoesNotFailOrRetryEventProcessing() {
        long eventId = insertEvent("support", "evt-sse-fail-pub", "ticket.created", "TKT-1");
        doThrow(new AmqpException("simulated fanout outage"))
                .when(rabbitTemplate).send(anyString(), anyString(), any(Message.class));
        try {
            eventRenderService.process(eventId);
        } finally {
            reset(rabbitTemplate);
        }

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM activity_event WHERE id = ?", String.class, eventId
        );
        Integer feedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feed_item WHERE event_id = ?", Integer.class, eventId
        );
        assertThat(status).isEqualTo("PROCESSED");
        assertThat(feedCount).isEqualTo(1);
    }

    @Test
    void reconnectRecoversMissedEventsViaUpdatesEndpoint() throws Exception {
        String token = TestJwtHelper.userToken();

        // Capture initial watermark while connected.
        long initialEventId = insertEvent("billing", "evt-rec-1", "invoice.created", "REC-1");
        eventRenderService.process(initialEventId);
        // Backdate created_at so watermark includes REC-1 immediately.
        jdbcTemplate.update("UPDATE feed_item SET created_at = '2026-12-26 00:00:00.000' WHERE event_id = ?", initialEventId);

        JsonNode page = jsonMapper.readTree(get("/api/feed?limit=10", token).body());
        long watermark = page.get("watermark").asLong();
        assertThat(watermark).isPositive();

        // Simulate client disconnect: process an event with no SSE client listening.
        long missedEventId = insertEvent("billing", "evt-rec-2", "invoice.paid", "REC-2");
        eventRenderService.process(missedEventId);

        // Reconnect and recover via /api/feed/updates?since=<lastWatermark>.
        JsonNode updates = jsonMapper.readTree(get("/api/feed/updates?since=" + watermark + "&limit=50", token).body());
        assertThat(updates.get("items").toString()).contains("REC-2");
    }

    @Test
    void closesStreamWhenShortLivedTokenExpires() throws Exception {
        String shortToken = mintToken("viewer-user", List.of("USER"), 2);
        try (SseTestClient client = SseTestClient.connect(port, shortToken)) {
            assertThat(client.response.statusCode()).isEqualTo(200);
            assertThat(client.awaitLine(l -> l.contains("connected"), 5)).isTrue();
            assertThat(client.eofReached.await(8, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(awaitCondition(() -> streamRegistry.activeConnections() == 0, 5)).isTrue();
    }

    @Test
    void pushesResumeAfterRabbitMqRestart() throws Exception {
        String token = TestJwtHelper.userToken();
        try (SseTestClient client = SseTestClient.connect(port, token)) {
            assertThat(client.awaitLine(l -> l.contains("connected"), 5)).isTrue();

            // Restart RabbitMQ container on the same fixed host port.
            rabbitmq.getDockerClient().restartContainerCmd(rabbitmq.getContainerId()).exec();

            // Wait for broker + fanout listener recovery without flooding MySQL.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
            CountDownLatch probeWait = new CountDownLatch(1);
            boolean resumed = false;
            int attempt = 0;
            while (System.nanoTime() < deadline && !resumed) {
                attempt++;
                try {
                    long id = insertEvent("support", "evt-restart-" + attempt, "ticket.resolved", "AFTER-RESTART-" + attempt);
                    eventRenderService.process(id);
                } catch (Exception ignored) {
                    // Broker still restarting.
                }
                if (client.awaitLine(l -> l.contains("AFTER-RESTART-"), 1)) {
                    resumed = true;
                } else {
                    probeWait.await(250, TimeUnit.MILLISECONDS);
                }
            }
            assertThat(resumed).isTrue();
        }
    }

    private ConfigurableApplicationContext startSecondInstance() {
        return new SpringApplicationBuilder(ActivityFeedApplication.class)
                .properties(
                        "server.port=0",
                        "DB_HOST=" + mysql.getHost(),
                        "DB_PORT=" + mysql.getMappedPort(3306),
                        "DB_NAME=" + mysql.getDatabaseName(),
                        "DB_USER=" + mysql.getUsername(),
                        "DB_PASSWORD=" + mysql.getPassword(),
                        "DB_SSL_MODE=DISABLED",
                        "RABBITMQ_HOST=" + rabbitmq.getHost(),
                        "RABBITMQ_PORT=" + rabbitmq.getAmqpPort(),
                        "RABBITMQ_USER=" + rabbitmq.getAdminUsername(),
                        "RABBITMQ_PASSWORD=" + rabbitmq.getAdminPassword(),
                        "eventripple.messaging.relay-enabled=false",
                        "eventripple.notify.enabled=false",
                        "eventripple.maintenance.enabled=false",
                        "eventripple.sse.heartbeat-interval-ms=300",
                        "eventripple.sse.max-connections=3",
                        "JWT_SECRET=" + JWT_SECRET
                )
                .run("--server.port=0");
    }

    private long insertEvent(String source, String externalId, String type, String subject) {
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, actor, subject, occurred_at)
                VALUES (?, ?, ?, 'Asha', ?, '2026-12-26 10:00:00.000')
                """,
                source, externalId, type, subject
        );
        return jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = ? AND external_id = ?",
                Long.class, source, externalId
        );
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .GET();
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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

    private static boolean awaitCondition(BooleanSupplier condition, long timeoutSeconds) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.onSpinWait();
        }
        return condition.getAsBoolean();
    }

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to allocate free port", ex);
        }
    }

    private static String mintToken(String sub, List<String> roles, long ttlSeconds) throws Exception {
        long now = Instant.now().getEpochSecond();
        String header = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
        String rolesJson = "[\"" + String.join("\",\"", roles) + "\"]";
        String payload = base64Url(
                "{\"sub\":\"" + sub + "\",\"roles\":" + rolesJson + ",\"iat\":" + now + ",\"exp\":" + (now + ttlSeconds) + "}"
        );
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }

    private static String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static final class SseTestClient implements AutoCloseable {
        final HttpResponse<InputStream> response;
        final List<String> lines = new CopyOnWriteArrayList<>();
        final CountDownLatch eofReached = new CountDownLatch(1);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final HttpClient httpClient;
        private final InputStream body;
        private final Thread reader;

        private SseTestClient(HttpClient httpClient, HttpResponse<InputStream> response) {
            this.httpClient = httpClient;
            this.response = response;
            this.body = response.body();
            this.reader = Thread.ofVirtual().start(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        lines.add(line);
                    }
                } catch (IOException ignored) {
                    // Stream closed.
                } finally {
                    eofReached.countDown();
                }
            });
        }

        static SseTestClient connect(int targetPort, String token) throws Exception {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + targetPort + "/api/feed/stream"))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "text/event-stream")
                    .GET()
                    .build();
            HttpResponse<InputStream> res = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            return new SseTestClient(client, res);
        }

        boolean awaitLine(java.util.function.Predicate<String> predicate, long timeoutSeconds) {
            return awaitCondition(() -> lines.stream().anyMatch(predicate), timeoutSeconds);
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    body.close();
                } catch (IOException ignored) {
                    // Already closed.
                }
                reader.interrupt();
                httpClient.close();
            }
        }
    }
}
