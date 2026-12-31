package com.eventripple.activityfeed.feed;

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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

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
class FeedAnalyticsIntegrationTest {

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
        jdbcTemplate.update("DELETE FROM feed_item");
    }

    @Test
    void returnsHourlyCountsGroupedBySourceAndValidatesHoursWindow() throws Exception {
        Instant nowHour = Instant.now().truncatedTo(ChronoUnit.HOURS);
        insertFeedItem(101L, "billing", nowHour.plusSeconds(10));
        insertFeedItem(102L, "billing", nowHour.plusSeconds(120));
        insertFeedItem(103L, "crm", nowHour.plusSeconds(200));
        // Outside 24h window -> excluded
        insertFeedItem(104L, "support", nowHour.minus(30, ChronoUnit.HOURS));

        assertThat(sendGet("/api/feed/analytics?hours=24", null).statusCode()).isEqualTo(401);
        assertThat(sendGet("/api/feed/analytics?hours=0", TestJwtHelper.userToken()).statusCode()).isEqualTo(400);
        assertThat(sendGet("/api/feed/analytics?hours=169", TestJwtHelper.userToken()).statusCode()).isEqualTo(400);

        HttpResponse<String> res = sendGet("/api/feed/analytics?hours=24", TestJwtHelper.userToken());
        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode json = jsonMapper.readTree(res.body());
        assertThat(json.get("hours").asInt()).isEqualTo(24);
        assertThat(json.get("total").asLong()).isEqualTo(3);
        assertThat(json.get("buckets")).hasSize(2);
        assertThat(json.get("buckets").get(0).get("source").asString()).isEqualTo("billing");
        assertThat(json.get("buckets").get(0).get("count").asLong()).isEqualTo(2);
        assertThat(json.get("buckets").get(1).get("source").asString()).isEqualTo("crm");
        assertThat(json.get("buckets").get(1).get("count").asLong()).isEqualTo(1);
    }

    @Test
    void alignsBucketsToLocalHoursUsingOffsetMinutesAndRejectsInvalidOffsets() throws Exception {
        assertThat(sendGet("/api/feed/analytics?hours=24&offsetMinutes=-841", TestJwtHelper.userToken()).statusCode()).isEqualTo(400);
        assertThat(sendGet("/api/feed/analytics?hours=24&offsetMinutes=841", TestJwtHelper.userToken()).statusCode()).isEqualTo(400);

        // Anchor to the middle of a fixed UTC hour at least 4h ago so both +330 and -300 stay inside a 24h window.
        Instant baseUtcHour = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(4, ChronoUnit.HOURS);
        // 10 min past the hour and 40 min past the hour:
        // Under UTC (0): same bucket (baseUtcHour)
        // Under IST (+330): straddles a :30 boundary -> two separate IST hour buckets!
        insertFeedItem(201L, "billing", baseUtcHour.plus(10, ChronoUnit.MINUTES));
        insertFeedItem(202L, "billing", baseUtcHour.plus(40, ChronoUnit.MINUTES));

        JsonNode utcJson = jsonMapper.readTree(sendGet("/api/feed/analytics?hours=24&offsetMinutes=0", TestJwtHelper.userToken()).body());
        assertThat(utcJson.get("buckets")).hasSize(1);
        assertThat(utcJson.get("buckets").get(0).get("hour").asString()).isEqualTo(baseUtcHour.toString());
        assertThat(utcJson.get("buckets").get(0).get("count").asLong()).isEqualTo(2);

        JsonNode istJson = jsonMapper.readTree(sendGet("/api/feed/analytics?hours=24&offsetMinutes=330", TestJwtHelper.userToken()).body());
        assertThat(istJson.get("buckets")).hasSize(2);
        assertThat(istJson.get("buckets").get(0).get("hour").asString())
                .isEqualTo(baseUtcHour.minus(30, ChronoUnit.MINUTES).toString());
        assertThat(istJson.get("buckets").get(0).get("count").asLong()).isEqualTo(1);
        assertThat(istJson.get("buckets").get(1).get("hour").asString())
                .isEqualTo(baseUtcHour.plus(30, ChronoUnit.MINUTES).toString());
        assertThat(istJson.get("buckets").get(1).get("count").asLong()).isEqualTo(1);

        // Negative offset (-300, EST, whole-hour offset): both land in same bucket timestamp as UTC instant.
        JsonNode estJson = jsonMapper.readTree(sendGet("/api/feed/analytics?hours=24&offsetMinutes=-300", TestJwtHelper.userToken()).body());
        assertThat(estJson.get("buckets")).hasSize(1);
        assertThat(estJson.get("buckets").get(0).get("hour").asString()).isEqualTo(baseUtcHour.toString());
        assertThat(estJson.get("buckets").get(0).get("count").asLong()).isEqualTo(2);
    }

    private void insertFeedItem(long eventId, String source, Instant occurredAt) {
        LocalDateTime dt = LocalDateTime.ofInstant(occurredAt, ZoneOffset.UTC);
        jdbcTemplate.update(
                """
                INSERT INTO feed_item (occurred_at, event_id, source, type, actor, subject, rendered_text, icon, notable)
                VALUES (?, ?, ?, 'test.event', 'Asha', 'SUB', 'Rendered text', 'file', false)
                """,
                dt, eventId, source
        );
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
