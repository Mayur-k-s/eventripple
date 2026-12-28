package com.eventripple.activityfeed;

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
                "JWT_SECRET=test-jwt-secret-that-is-at-least-32-bytes-long!",
                "CORS_ALLOWED_ORIGINS=https://app.eventripple.local"
        }
)
@Testcontainers
class SecurityIntegrationTest {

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
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
    }

    @Test
    void healthAndReadinessAreOpenWithoutToken() throws Exception {
        assertThat(send("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void missingExpiredAndWronglySignedTokensReturn401ApiError() throws Exception {
        HttpResponse<String> missing = send("GET", "/api/feed", null, null);
        assertThat(missing.statusCode()).isEqualTo(401);
        assertStandardError(missing.body(), 401);

        HttpResponse<String> expired = send("GET", "/api/feed", null, TestJwtHelper.expiredToken());
        assertThat(expired.statusCode()).isEqualTo(401);
        assertStandardError(expired.body(), 401);

        HttpResponse<String> badSig = send("GET", "/api/feed", null, TestJwtHelper.wronglySignedToken());
        assertThat(badSig.statusCode()).isEqualTo(401);
        assertStandardError(badSig.body(), 401);
    }

    @Test
    void userRoleCanReadFeedAndTemplatesAndPreviewDraftButCannotAccessAdminEndpoints() throws Exception {
        String user = TestJwtHelper.userToken();
        String admin = TestJwtHelper.adminToken();

        // Seed one template so we can verify member still gets 403 on PUT and DELETE.
        HttpResponse<String> seeded = send("POST", "/api/feed-templates", """
                { "eventType": "seed.existing", "template": "{{actor}}", "notable": false }
                """, admin);
        assertThat(seeded.statusCode()).isEqualTo(201);
        long templateId = jsonMapper.readTree(seeded.body()).get("id").asLong();

        assertThat(send("GET", "/api/feed", null, user).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/feed-templates", null, user).statusCode()).isEqualTo(200);

        // Admin-only read endpoints and sub-paths: member gets 403, admin gets 200.
        for (String path : new String[]{"/api/notifications", "/api/notifications/1", "/api/failed-events", "/api/failed-events/1"}) {
            HttpResponse<String> memberRes = send("GET", path, null, user);
            assertThat(memberRes.statusCode()).as("member GET %s", path).isEqualTo(403);
            assertStandardError(memberRes.body(), 403);
        }
        assertThat(send("GET", "/api/notifications", null, admin).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/failed-events", null, admin).statusCode()).isEqualTo(200);

        // Unsaved template preview is allowed for any signed-in user (member 200, admin 200, unauth 401) and saves nothing.
        String draftBody = """
                {
                  "eventType": "invoice.paid",
                  "template": "Payment of {{data.amount|money:data.currency}} received from {{subject}}",
                  "icon": "Card",
                  "notable": true,
                  "sample": {
                    "source": "billing",
                    "type": "invoice.paid",
                    "occurredAt": "2026-12-26T10:00:00Z",
                    "actor": "Asha",
                    "actorId": "u-1",
                    "subject": "Acme",
                    "data": { "amount": 12000, "currency": "INR" }
                  }
                }
                """;
        assertThat(send("POST", "/api/feed-templates/preview", draftBody, null).statusCode()).isEqualTo(401);
        HttpResponse<String> memberPreview = send("POST", "/api/feed-templates/preview", draftBody, user);
        assertThat(memberPreview.statusCode()).isEqualTo(200);
        assertThat(jsonMapper.readTree(memberPreview.body()).get("text").asString())
                .isEqualTo("Payment of \u20b912,000 received from Acme");
        assertThat(send("POST", "/api/feed-templates/preview", draftBody, admin).statusCode()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM feed_template", Integer.class)).isEqualTo(1);

        // Preview rule must NOT loosen ADMIN-only template write rules (create, update, delete).
        HttpResponse<String> createTpl = send("POST", "/api/feed-templates", """
                { "eventType": "invoice.created", "template": "t", "notable": false }
                """, user);
        assertThat(createTpl.statusCode()).isEqualTo(403);
        assertStandardError(createTpl.body(), 403);

        HttpResponse<String> updateTpl = send("PUT", "/api/feed-templates/" + templateId, """
                { "eventType": "seed.existing", "template": "changed", "notable": true, "version": 0 }
                """, user);
        assertThat(updateTpl.statusCode()).isEqualTo(403);
        assertStandardError(updateTpl.body(), 403);

        HttpResponse<String> deleteTpl = send("DELETE", "/api/feed-templates/" + templateId, null, user);
        assertThat(deleteTpl.statusCode()).isEqualTo(403);
        assertStandardError(deleteTpl.body(), 403);

        HttpResponse<String> postEvent = send("POST", "/api/events", """
                { "source": "billing", "type": "invoice.created", "occurredAt": "2026-12-26T10:00:00Z" }
                """, user);
        assertThat(postEvent.statusCode()).isEqualTo(403);
        assertStandardError(postEvent.body(), 403);

        HttpResponse<String> postTest = send("POST", "/api/events/test", """
                { "source": "billing", "type": "invoice.created", "occurredAt": "2026-12-26T10:00:00Z" }
                """, user);
        assertThat(postTest.statusCode()).isEqualTo(403);
        assertStandardError(postTest.body(), 403);
    }

    @Test
    void serviceTokenCanOnlyPostItsOwnSource() throws Exception {
        String billing = TestJwtHelper.serviceToken("billing");

        HttpResponse<String> ownSource = send("POST", "/api/events", """
                { "id": "svc-1", "source": "billing", "type": "invoice.created", "occurredAt": "2026-12-26T10:00:00Z" }
                """, billing);
        assertThat(ownSource.statusCode()).isEqualTo(202);

        HttpResponse<String> otherSource = send("POST", "/api/events", """
                { "id": "svc-2", "source": "crm", "type": "deal.won", "occurredAt": "2026-12-26T10:00:00Z" }
                """, billing);
        assertThat(otherSource.statusCode()).isEqualTo(403);
        assertStandardError(otherSource.body(), 403);

        HttpResponse<String> testEndpoint = send("POST", "/api/events/test", """
                { "id": "svc-3", "source": "billing", "type": "invoice.created", "occurredAt": "2026-12-26T10:00:00Z" }
                """, billing);
        assertThat(testEndpoint.statusCode()).isEqualTo(403);
        assertStandardError(testEndpoint.body(), 403);
    }

    @Test
    void adminCanWriteTemplatesAndPostTestEvents() throws Exception {
        String admin = TestJwtHelper.adminToken();

        HttpResponse<String> tpl = send("POST", "/api/feed-templates", """
                { "eventType": "invoice.created", "template": "{{actor}} created {{subject}}", "notable": false }
                """, admin);
        assertThat(tpl.statusCode()).isEqualTo(201);

        HttpResponse<String> testEvent = send("POST", "/api/events/test", """
                { "id": "adm-1", "source": "crm", "type": "deal.won", "occurredAt": "2026-12-26T10:00:00Z" }
                """, admin);
        assertThat(testEvent.statusCode()).isEqualTo(202);
    }

    @Test
    void corsAllowsConfiguredOriginAndBlocksUnknownOrigin() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> allowed = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/api/feed"))
                            .header("Origin", "https://app.eventripple.local")
                            .header("Access-Control-Request-Method", "GET")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin"))
                    .contains("https://app.eventripple.local");

            HttpResponse<String> blocked = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/api/feed"))
                            .header("Origin", "https://evil.example")
                            .header("Access-Control-Request-Method", "GET")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(blocked.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        }
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path));
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            if (body != null) {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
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
        assertThat(json.get("fieldErrors").isArray()).isTrue();
    }
}
