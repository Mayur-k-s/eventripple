package com.eventripple.activityfeed.event;

import com.eventripple.activityfeed.TestJwtHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!"
        }
)
@Testcontainers
class EventDetailIntegrationTest {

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
    void enforcesRoleBasedFieldVisibilityAndAuthRules() throws Exception {
        jdbcTemplate.update(
                """
                INSERT INTO activity_event (source, external_id, type, actor, actor_id, subject, occurred_at, data, status, attempts, failure_reason)
                VALUES ('billing', 'evt-detail-1', 'payment.received', 'Asha', 'u-1', 'Acme', '2026-12-28 10:00:00.000',
                        '{"amount":12000,"currency":"INR"}', 'FAILED', 4, 'Sensitive failure detail')
                """
        );
        long eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM activity_event WHERE source = 'billing' AND external_id = 'evt-detail-1'",
                Long.class
        );
        jdbcTemplate.update(
                """
                INSERT INTO notification_delivery (event_id, message, status, attempts, next_attempt_at, last_error)
                VALUES (?, 'Payment of INR 12000', 'FAILED', 5, '2026-12-28 10:05:00.000', 'Slack HTTP 500')
                """,
                eventId
        );

        // Unauthenticated -> 401
        assertThat(sendGet("/api/events/" + eventId, null).statusCode()).isEqualTo(401);
        // Service token -> 403
        assertThat(sendGet("/api/events/" + eventId, TestJwtHelper.serviceToken("billing")).statusCode()).isEqualTo(403);
        // Missing event -> 404
        assertThat(sendGet("/api/events/99999999", TestJwtHelper.adminToken()).statusCode()).isEqualTo(404);

        // Admin receives raw data, failureReason, and Slack lastError.
        HttpResponse<String> adminRes = sendGet("/api/events/" + eventId, TestJwtHelper.adminToken());
        assertThat(adminRes.statusCode()).isEqualTo(200);
        JsonNode adminJson = jsonMapper.readTree(adminRes.body());
        assertThat(adminJson.get("id").asLong()).isEqualTo(eventId);
        assertThat(adminJson.get("source").asString()).isEqualTo("billing");
        assertThat(adminJson.get("status").asString()).isEqualTo("FAILED");
        assertThat(adminJson.get("attempts").asInt()).isEqualTo(4);
        assertThat(adminJson.get("failureReason").asString()).isEqualTo("Sensitive failure detail");
        assertThat(adminJson.get("data").get("amount").asInt()).isEqualTo(12000);
        assertThat(adminJson.get("notification").get("status").asString()).isEqualTo("FAILED");
        assertThat(adminJson.get("notification").get("lastError").asString()).isEqualTo("Slack HTTP 500");

        // User sees metadata and processing/Slack status, NEVER raw data, failureReason, or Slack lastError.
        HttpResponse<String> userRes = sendGet("/api/events/" + eventId, TestJwtHelper.userToken());
        assertThat(userRes.statusCode()).isEqualTo(200);
        assertThat(userRes.body())
                .doesNotContain("Sensitive failure detail")
                .doesNotContain("Slack HTTP 500")
                .doesNotContain("12000");
        JsonNode userJson = jsonMapper.readTree(userRes.body());
        assertThat(userJson.get("status").asString()).isEqualTo("FAILED");
        assertThat(userJson.get("attempts").asInt()).isEqualTo(4);
        assertThat(userJson.get("failureReason").isNull()).isTrue();
        assertThat(userJson.get("data").isNull()).isTrue();
        assertThat(userJson.get("notification").get("status").asString()).isEqualTo("FAILED");
        assertThat(userJson.get("notification").get("lastError").isNull()).isTrue();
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
}
