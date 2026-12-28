package com.eventripple.activityfeed;

import com.eventripple.activityfeed.config.SlackProperties;
import com.eventripple.activityfeed.messaging.OutboxRelay;
import com.eventripple.activityfeed.notify.service.NotificationSender;
import com.eventripple.activityfeed.notify.service.SlackWebhookNotifier;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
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
                "eventripple.notify.enabled=false",
                "eventripple.maintenance.enabled=false",
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class EndToEndFlowIntegrationTest {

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
    private OutboxRelay outboxRelay;

    @Autowired
    private Clock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    void resetState() {
        wireMock.resetAll();
        jdbcTemplate.update("DELETE FROM failed_event");
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void fullFlowIngestRelayRenderFeedSlackAndMonthBoundaryPaging() throws Exception {
        wireMock.stubFor(post(urlEqualTo("/hooks/e2e"))
                .willReturn(aResponse().withStatus(200)));

        // 1. Admin creates a notable template and previews it.
        HttpResponse<String> tplRes = send("POST", "/api/feed-templates", """
                {
                  "eventType": "invoice.paid",
                  "template": "{{actor|title}} paid {{subject}} ({{data.amount|money:data.currency}})",
                  "icon": "CreditCard",
                  "notable": true
                }
                """, TestJwtHelper.adminToken());
        assertThat(tplRes.statusCode()).isEqualTo(201);
        long templateId = jsonMapper.readTree(tplRes.body()).get("id").asLong();

        HttpResponse<String> previewRes = send("POST", "/api/feed-templates/" + templateId + "/preview", """
                {
                  "source": "billing",
                  "actor": "asha rao",
                  "subject": "INV-PREV",
                  "data": { "amount": 500, "currency": "INR" }
                }
                """, TestJwtHelper.userToken());
        assertThat(previewRes.statusCode()).isEqualTo(200);
        assertThat(previewRes.body()).contains("Asha Rao paid INV-PREV");

        // 2. Send two events across a month boundary (2026-11-30T23:59:59.999Z and 2026-12-01T00:00:00.000Z).
        HttpResponse<String> e1 = send("POST", "/api/events", """
                {
                  "id": "e2e-nov-boundary",
                  "source": "billing",
                  "type": "invoice.paid",
                  "occurredAt": "2026-11-30T23:59:59.999Z",
                  "actor": "asha rao",
                  "actorId": "u-e2e-1",
                  "subject": "INV-NOV",
                  "data": { "amount": 1200.50, "currency": "INR" }
                }
                """, TestJwtHelper.serviceToken("billing"));
        HttpResponse<String> e2 = send("POST", "/api/events", """
                {
                  "id": "e2e-dec-boundary",
                  "source": "billing",
                  "type": "invoice.paid",
                  "occurredAt": "2026-12-01T00:00:00.000Z",
                  "actor": "rohan",
                  "actorId": "u-e2e-2",
                  "subject": "INV-DEC",
                  "data": { "amount": 900, "currency": "USD" }
                }
                """, TestJwtHelper.serviceToken("billing"));
        assertThat(e1.statusCode()).isEqualTo(202);
        assertThat(e2.statusCode()).isEqualTo(202);

        // 3. Relay publishes both; wait for worker to process both into feed_item + notification_delivery.
        assertThat(outboxRelay.relayOnce()).isEqualTo(2);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer feedCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM feed_item", Integer.class);
            assertThat(feedCount).isEqualTo(2);
        });

        // Verify partition placement across month boundary.
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feed_item PARTITION (p2026_11) WHERE subject = 'INV-NOV'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feed_item PARTITION (p2026_12) WHERE subject = 'INV-DEC'", Integer.class))
                .isEqualTo(1);

        // 4. Cursor paging across month boundary while a new event arrives does not duplicate or skip.
        JsonNode page1 = jsonMapper.readTree(
                send("GET", "/api/feed?limit=1", null, TestJwtHelper.userToken()).body());
        assertThat(page1.get("items")).hasSize(1);
        assertThat(page1.get("items").get(0).get("subject").asString()).isEqualTo("INV-DEC");
        String cursor = page1.get("nextCursor").asString();
        assertThat(cursor).isNotBlank();

        // Arrive a brand-new event while user pages to page 2.
        send("POST", "/api/events", """
                {
                  "id": "e2e-mid-page",
                  "source": "billing",
                  "type": "invoice.paid",
                  "occurredAt": "2026-12-01T00:05:00.000Z",
                  "actor": "neha",
                  "actorId": "u-e2e-3",
                  "subject": "INV-NEW",
                  "data": { "amount": 50, "currency": "USD" }
                }
                """, TestJwtHelper.serviceToken("billing"));
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM feed_item", Integer.class)).isEqualTo(3);
        });

        JsonNode page2 = jsonMapper.readTree(
                send("GET", "/api/feed?limit=1&cursor=" + cursor, null, TestJwtHelper.userToken()).body());
        assertThat(page2.get("items")).hasSize(1);
        assertThat(page2.get("items").get(0).get("subject").asString()).isEqualTo("INV-NOV");

        // 5. Facets list all three actors.
        JsonNode facets = jsonMapper.readTree(
                send("GET", "/api/feed/facets", null, TestJwtHelper.userToken()).body());
        assertThat(facets.get("actors")).hasSize(3);

        // 6. Slack sender delivers notifications via WireMock and /api/notifications shows SENT.
        jdbcTemplate.update(
                "UPDATE notification_delivery SET next_attempt_at = ?",
                LocalDateTime.ofInstant(clock.instant().minusSeconds(1), ZoneOffset.UTC));
        SlackProperties slackProps = new SlackProperties();
        slackProps.setMode("slack");
        slackProps.setWebhookUrl(wireMock.baseUrl() + "/hooks/e2e");
        slackProps.setLeaseSeconds(30);
        slackProps.setMaxAttempts(5);
        NotificationSender sender = new NotificationSender(
                jdbcTemplate, new SlackWebhookNotifier(slackProps, clock), slackProps, clock, transactionManager, metrics);
        for (int i = 0; i < 3; i++) {
            assertThat(sender.sendNextDue()).isTrue();
        }
        wireMock.verify(postRequestedFor(urlEqualTo("/hooks/e2e")).withRequestBody(containing("INV-DEC")));
        List<String> statuses = jdbcTemplate.queryForList("SELECT status FROM notification_delivery", String.class);
        assertThat(statuses).containsExactly("SENT", "SENT", "SENT");

        JsonNode notifications = jsonMapper.readTree(
                send("GET", "/api/notifications?page=0&size=10", null, TestJwtHelper.adminToken()).body());
        assertThat(notifications.get("items")).hasSize(3);
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json");
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.method(method, HttpRequest.BodyPublishers.ofString(body));
            }
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
