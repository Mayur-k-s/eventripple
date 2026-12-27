package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.template.repository.FeedTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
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
                "eventripple.messaging.dlq-consumer-enabled=false",
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "eventripple.messaging.relay-interval-ms=60000",
                "eventripple.messaging.retry-delays-ms[0]=100",
                "eventripple.messaging.retry-delays-ms[1]=150",
                "eventripple.messaging.retry-delays-ms[2]=200",
                "management.endpoint.health.show-details=always",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class MessagingIntegrationTest {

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
    private OutboxRelay outboxRelay;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @MockitoSpyBean
    private ConfirmedRabbitPublisher confirmedRabbitPublisher;

    @MockitoSpyBean
    private FeedTemplateRepository feedTemplateRepository;

    @BeforeEach
    void cleanState() {
        reset(confirmedRabbitPublisher, feedTemplateRepository);
        jdbcTemplate.update("DELETE FROM failed_event");
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
        while (rabbitTemplate.receive(RabbitConfig.DLQ_QUEUE) != null) {
            // Drain DLQ between tests.
        }
        while (rabbitTemplate.receive(RabbitConfig.DLQ_PARKING_QUEUE) != null) {
            // Drain DLQ parking between tests.
        }
    }

    @Test
    void eventFlowsThroughRelayAndWorkerIntoFeedItemAndProcessedStatus() {
        jdbcTemplate.update(
                """
                INSERT INTO feed_template (event_type, template, icon, notable)
                VALUES ('invoice.created', '{{actor|title}} created {{subject}}', 'File', true)
                """
        );
        long eventId = insertEventWithOutbox("billing", "evt-ok-1", "invoice.created", "asha", "u-1", "INV-10", "{}");

        int published = outboxRelay.relayOnce();
        assertThat(published).isEqualTo(1);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(eventStatus(eventId)).isEqualTo("PROCESSED");
            assertThat(count("feed_item")).isEqualTo(1);
        });

        Map<String, Object> feedRow = jdbcTemplate.queryForMap(
                "SELECT rendered_text, icon, notable FROM feed_item WHERE event_id = ?",
                eventId
        );
        assertThat(feedRow.get("rendered_text")).isEqualTo("Asha created INV-10");
        assertThat(feedRow.get("icon")).isEqualTo("File");
        assertThat(feedRow.get("notable")).isEqualTo(true);

        assertThat(publishedAt(eventId)).isNotNull();
    }

    @Test
    void sameMessageDeliveredTwiceCreatesOneFeedItem() {
        long eventId = insertEventWithOutbox("billing", "evt-dup-msg", "invoice.created", "Asha", "u-1", "INV-2", null);

        assertThat(confirmedRabbitPublisher.publishAndConfirm(
                RabbitConfig.EVENTS_EXCHANGE, RabbitConfig.EVENTS_ROUTING_KEY, eventId)).isTrue();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(eventStatus(eventId)).isEqualTo("PROCESSED"));

        assertThat(confirmedRabbitPublisher.publishAndConfirm(
                RabbitConfig.EVENTS_EXCHANGE, RabbitConfig.EVENTS_ROUTING_KEY, eventId)).isTrue();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(count("feed_item")).isEqualTo(1));
    }

    @Test
    void twoRelaysRunningTogetherClaimDifferentRows() throws Exception {
        for (int i = 0; i < 6; i++) {
            insertEventWithOutbox("billing", "evt-skip-" + i, "invoice.created", "Asha", "u-1", "S-" + i, null);
        }

        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return outboxRelay.relayOnce();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return outboxRelay.relayOnce();
            });
            start.countDown();
            assertThat(f1.get() + f2.get()).isEqualTo(6);
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(count("feed_item")).isEqualTo(6));
    }

    @Test
    void whenRabbitUnavailableRowStaysUnpublishedThenPublishesLater() {
        long eventId = insertEventWithOutbox("billing", "evt-down-1", "invoice.created", "Asha", "u-1", "INV-9", null);

        doThrow(new RuntimeException("RabbitMQ unavailable"))
                .when(confirmedRabbitPublisher).sendAsync(anyString(), anyString(), anyLong());

        assertThat(outboxRelay.relayOnce()).isZero();
        assertThat(publishedAt(eventId)).isNull();

        reset(confirmedRabbitPublisher);
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        assertThat(publishedAt(eventId)).isNotNull();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(eventStatus(eventId)).isEqualTo("PROCESSED"));
    }

    @Test
    void temporaryFailureSucceedsOnDelayedRetry() {
        long eventId = insertEventWithOutbox("billing", "evt-temp-fail", "invoice.created", "Asha", "u-1", "INV-5", null);
        AtomicInteger calls = new AtomicInteger();

        doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("Temporary DB blip");
            }
            return java.util.Optional.empty();
        }).when(feedTemplateRepository).findByEventType("invoice.created");

        outboxRelay.relayOnce();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(eventStatus(eventId)).isEqualTo("PROCESSED");
            assertThat(eventAttempts(eventId)).isEqualTo(1);
            assertThat(count("feed_item")).isEqualTo(1);
        });
    }

    @Test
    void permanentFailureStopsAfterFourAttemptsAndPublishesToDlqWithoutPayload() {
        long eventId = insertEventWithOutbox(
                "billing",
                "evt-perm-fail",
                "invoice.created",
                "Asha",
                "u-1",
                "INV-66",
                "{\"secret\":\"do-not-leak\"}"
        );

        doThrow(new RuntimeException("Permanent render failure"))
                .when(feedTemplateRepository).findByEventType("invoice.created");

        outboxRelay.relayOnce();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(eventStatus(eventId)).isEqualTo("FAILED");
            assertThat(eventAttempts(eventId)).isEqualTo(4);
        });

        String reason = jdbcTemplate.queryForObject(
                "SELECT failure_reason FROM activity_event WHERE id = ?",
                String.class,
                eventId
        );
        assertThat(reason).contains("Permanent render failure").doesNotContain("do-not-leak");

        Message dlqMessage = rabbitTemplate.receive(RabbitConfig.DLQ_QUEUE, 5000);
        assertThat(dlqMessage).isNotNull();
        assertThat(new String(dlqMessage.getBody(), StandardCharsets.UTF_8)).isEqualTo(Long.toString(eventId));
    }

    @Test
    void missingPlaceholderUnknownTypeLongTextAndFacetsAreHandled() {
        jdbcTemplate.update(
                """
                INSERT INTO feed_template (event_type, template, icon, notable)
                VALUES ('ticket.updated', '{{actor}} updated {{subject}} {{data.note}}', 'Ticket', false)
                """
        );
        String longNote = "n".repeat(1200);
        long e1 = insertEventWithOutbox(
                "support",
                "evt-long",
                "ticket.updated",
                "Maya",
                "usr-9",
                "T-1",
                "{\"note\":\"" + longNote + "\"}"
        );
        long e2 = insertEventWithOutbox("crm", "evt-unknown", "deal.archived", "Ravi", null, null, null);
        long e3 = insertEventWithOutbox("crm", "evt-id-only", "deal.archived", null, "usr-only", "D-2", null);

        outboxRelay.relayOnce();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(count("feed_item")).isEqualTo(3));

        String text1 = jdbcTemplate.queryForObject("SELECT rendered_text FROM feed_item WHERE event_id = ?", String.class, e1);
        assertThat(text1).hasSize(1000);

        String text2 = jdbcTemplate.queryForObject("SELECT rendered_text FROM feed_item WHERE event_id = ?", String.class, e2);
        assertThat(text2).isEqualTo("Ravi \u00b7 deal.archived \u00b7 \u2014");

        String text3 = jdbcTemplate.queryForObject("SELECT rendered_text FROM feed_item WHERE event_id = ?", String.class, e3);
        assertThat(text3).isEqualTo("\u2014 \u00b7 deal.archived \u00b7 D-2");

        List<Map<String, Object>> actorIdFacets = jdbcTemplate.queryForList(
                "SELECT value, label FROM feed_facet WHERE kind = 'actor_id' ORDER BY value"
        );
        assertThat(actorIdFacets).containsExactly(
                Map.of("value", "usr-9", "label", "Maya"),
                Map.of("value", "usr-only", "label", "usr-only")
        );

        List<Map<String, Object>> actorFacets = jdbcTemplate.queryForList(
                "SELECT value, label FROM feed_facet WHERE kind = 'actor'"
        );
        assertThat(actorFacets).containsExactly(Map.of("value", "Ravi", "label", "Ravi"));
    }

    @Test
    void readinessDependsOnDbOnlyWhileHealthReportsRabbit() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> readiness = client.send(
                    HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/actuator/health/readiness")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(readiness.statusCode()).isEqualTo(200);
            assertThat(readiness.body()).contains("\"status\":\"UP\"").doesNotContain("rabbit");

            HttpResponse<String> health = client.send(
                    HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).contains("\"status\":\"UP\"").contains("\"rabbit\"");
        }
    }

    private long insertEventWithOutbox(
            String source,
            String externalId,
            String type,
            String actor,
            String actorId,
            String subject,
            String dataJson
    ) {
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, actor, actor_id, subject, occurred_at, data)
                VALUES (?, ?, ?, ?, ?, ?, '2026-12-25 10:00:00.000', ?)
                """,
                source, externalId, type, actor, actorId, subject, dataJson
        );
        Long eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = ? AND external_id = ?",
                Long.class,
                source,
                externalId
        );
        jdbcTemplate.update("INSERT INTO outbox (event_id) VALUES (?)", eventId);
        return eventId;
    }

    private String eventStatus(long eventId) {
        return jdbcTemplate.queryForObject("SELECT status FROM activity_event WHERE id = ?", String.class, eventId);
    }

    private int eventAttempts(long eventId) {
        Integer value = jdbcTemplate.queryForObject("SELECT attempts FROM activity_event WHERE id = ?", Integer.class, eventId);
        return value == null ? 0 : value;
    }

    private Object publishedAt(long eventId) {
        return jdbcTemplate.queryForObject("SELECT published_at FROM outbox WHERE event_id = ?", Object.class, eventId);
    }

    private int count(String table) {
        Integer value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }
}
