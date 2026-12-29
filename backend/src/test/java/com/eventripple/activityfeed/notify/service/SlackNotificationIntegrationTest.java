package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.TestJwtHelper;
import com.eventripple.activityfeed.config.SlackProperties;
import com.eventripple.activityfeed.messaging.EventRenderService;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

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
                "spring.jpa.properties.hibernate.generate_statistics=true",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class SlackNotificationIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management");

    static WireMockServer wireMock;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventRenderService eventRenderService;

    @Autowired
    private Clock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private EventRippleMetrics metrics;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @BeforeEach
    void cleanState() {
        wireMock.resetAll();
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void notableEventCreatesEscapedDeliveryInSameTxAndNonNotableDoesNot() {
        jdbcTemplate.update(
                "INSERT INTO feed_template (event_type, template, icon, notable) VALUES ('alert.raised', '{{subject}}', 'Alert', true)"
        );
        jdbcTemplate.update(
                "INSERT INTO feed_template (event_type, template, icon, notable) VALUES ('note.added', '{{subject}}', 'Note', false)"
        );

        long notableId = insertEvent("support", "evt-notable", "alert.raised", "<!channel> A & B > C");
        long normalId = insertEvent("support", "evt-normal", "note.added", "Regular update");

        eventRenderService.process(notableId);
        eventRenderService.process(normalId);

        List<Map<String, Object>> deliveries = jdbcTemplate.queryForList(
                "SELECT event_id, message, status, attempts FROM notification_delivery"
        );
        assertThat(deliveries).hasSize(1);
        assertThat(deliveries.get(0).get("event_id")).isEqualTo(notableId);
        // Stored unescaped in DB; escaped only when sent to Slack
        assertThat(deliveries.get(0).get("message")).isEqualTo("<!channel> A & B > C");
        assertThat(deliveries.get(0).get("status")).isEqualTo("PENDING");
    }

    @Test
    void wireMock200MarksSentAnd429HonoursRetryAfterAnd500FailsAfterFiveAttempts() {
        wireMock.stubFor(post(urlEqualTo("/hooks/secret-token"))
                .willReturn(aResponse().withStatus(200)));

        NotificationSender sender = createSender("/hooks/secret-token", 1);

        long e1 = insertEvent("billing", "evt-200", "invoice.paid", "Paid");
        insertPendingDelivery(e1, "<!channel> Paid & <ok> > 0");
        assertThat(sender.sendNextDue()).isTrue();

        Map<String, Object> row1 = jdbcTemplate.queryForMap(
                "SELECT status, attempts, sent_at, last_error FROM notification_delivery WHERE event_id = ?", e1);
        assertThat(row1.get("status")).as("last_error=%s", row1.get("last_error")).isEqualTo("SENT");
        assertThat(row1.get("attempts")).isEqualTo(1);
        assertThat(row1.get("sent_at")).isNotNull();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/hooks/secret-token"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(containing("&lt;!channel&gt; Paid &amp; &lt;ok&gt; &gt; 0")));
        // Calling sendNextDue() again after SENT must not re-claim or re-send.
        assertThat(sender.sendNextDue()).isFalse();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/hooks/secret-token")));

        // 429 with Retry-After: 42
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/hooks/secret-token"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "42")));

        long e2 = insertEvent("billing", "evt-429", "invoice.paid", "Rate limit");
        insertPendingDelivery(e2, "Rate limited message");
        Instant before = clock.instant();
        assertThat(sender.sendNextDue()).isTrue();

        Map<String, Object> row2 = jdbcTemplate.queryForMap(
                "SELECT status, attempts, next_attempt_at, last_error FROM notification_delivery WHERE event_id = ?", e2);
        assertThat(row2.get("status")).isEqualTo("PENDING");
        assertThat(row2.get("attempts")).isEqualTo(1);
        LocalDateTime nextAttempt = (LocalDateTime) row2.get("next_attempt_at");
        assertThat(Duration.between(before, nextAttempt.toInstant(ZoneOffset.UTC)).getSeconds())
                .isBetween(38L, 45L);

        // 500 x 5 -> FAILED, never leaks webhook URL/token
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/hooks/secret-token"))
                .willReturn(aResponse().withStatus(500).withBody("internal")));

        long e3 = insertEvent("billing", "evt-500", "invoice.paid", "Fail");
        insertPendingDelivery(e3, "Always failing");
        for (int attempt = 1; attempt <= 5; attempt++) {
            jdbcTemplate.update(
                    "UPDATE notification_delivery SET next_attempt_at = ? WHERE event_id = ?",
                    LocalDateTime.ofInstant(clock.instant().minusSeconds(1), ZoneOffset.UTC),
                    e3
            );
            assertThat(sender.sendNextDue()).isTrue();
        }

        Map<String, Object> row3 = jdbcTemplate.queryForMap(
                "SELECT status, attempts, last_error FROM notification_delivery WHERE event_id = ?", e3);
        assertThat(row3.get("status")).isEqualTo("FAILED");
        assertThat(row3.get("attempts")).isEqualTo(5);
        assertThat(String.valueOf(row3.get("last_error")))
                .contains("HTTP 500")
                .doesNotContain("secret-token");
    }

    @Test
    void networkCallRunsOutsideDatabaseTransactionAndConcurrentClaimersTakeDistinctRows() throws Exception {
        AtomicBoolean txActiveDuringSend = new AtomicBoolean(true);
        SlackProperties props = new SlackProperties();
        props.setLeaseSeconds(30);
        NotificationSender checkingSender = new NotificationSender(
                jdbcTemplate,
                msg -> txActiveDuringSend.set(TransactionSynchronizationManager.isActualTransactionActive()),
                props,
                clock,
                transactionManager,
                metrics
        );

        long e1 = insertEvent("crm", "evt-tx-check", "deal.won", "Won");
        insertPendingDelivery(e1, "Deal won");
        assertThat(checkingSender.sendNextDue()).isTrue();
        assertThat(txActiveDuringSend.get()).isFalse();

        // Concurrent claimers on a single row -> only one wins
        long e2 = insertEvent("crm", "evt-race-slack", "deal.won", "Race");
        insertPendingDelivery(e2, "Race row");
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<NotificationSender.ClaimedDelivery> f1 = pool.submit(() -> {
                start.await();
                return checkingSender.claimNextDue();
            });
            Future<NotificationSender.ClaimedDelivery> f2 = pool.submit(() -> {
                start.await();
                return checkingSender.claimNextDue();
            });
            start.countDown();
            long claimedCount = Stream.of(f1.get(), f2.get()).filter(Objects::nonNull).count();
            assertThat(claimedCount).isEqualTo(1);
        }
    }

    @Test
    void notificationsEndpointHasNoNPlusOneQueries() throws Exception {
        for (int i = 1; i <= 5; i++) {
            long id = insertEvent("billing", "evt-n1-" + i, "invoice.paid", "Sub " + i);
            insertPendingDelivery(id, "Msg " + i);
        }

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        JsonNode p1 = getJson("/api/notifications?page=0&size=1");
        long statementsForOne = stats.getPrepareStatementCount();
        assertThat(p1.get("items")).hasSize(1);
        assertThat(p1.get("items").get(0).get("eventSource").asString()).isEqualTo("billing");

        stats.clear();
        JsonNode p5 = getJson("/api/notifications?page=0&size=5");
        long statementsForFive = stats.getPrepareStatementCount();
        assertThat(p5.get("items")).hasSize(5);

        assertThat(statementsForFive).isEqualTo(statementsForOne);
    }

    private NotificationSender createSender(String hookPath, long baseBackoffSeconds) {
        SlackProperties props = new SlackProperties();
        props.setMode("slack");
        props.setWebhookUrl(wireMock.baseUrl() + hookPath);
        props.setMaxAttempts(5);
        props.setBaseBackoffSeconds(baseBackoffSeconds);
        props.setLeaseSeconds(30);
        SlackWebhookNotifier notifier = new SlackWebhookNotifier(props, clock);
        return new NotificationSender(jdbcTemplate, notifier, props, clock, transactionManager, metrics);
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

    private void insertPendingDelivery(long eventId, String message) {
        jdbcTemplate.update(
                """
                INSERT INTO notification_delivery (event_id, message, status, attempts, next_attempt_at)
                VALUES (?, ?, 'PENDING', 0, ?)
                """,
                eventId, message, LocalDateTime.ofInstant(clock.instant().minusSeconds(1), ZoneOffset.UTC)
        );
    }

    private JsonNode getJson(String path) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> res = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + path))
                            .header("Authorization", "Bearer " + TestJwtHelper.adminToken())
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(res.statusCode()).isEqualTo(200);
            return jsonMapper.readTree(res.body());
        }
    }
}
