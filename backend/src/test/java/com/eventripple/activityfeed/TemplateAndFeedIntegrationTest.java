package com.eventripple.activityfeed;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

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
class TemplateAndFeedIntegrationTest {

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
    private EntityManagerFactory entityManagerFactory;

    @MockitoSpyBean
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM notification_delivery");
        jdbcTemplate.update("DELETE FROM outbox");
        jdbcTemplate.update("DELETE FROM feed_item");
        jdbcTemplate.update("DELETE FROM feed_template");
        jdbcTemplate.update("DELETE FROM feed_facet");
        jdbcTemplate.update("DELETE FROM activity_event");
        clearInvocations(namedParameterJdbcTemplate);
    }

    @Test
    void templateCrudOptimisticLockPreviewAndHistoryImmutability() throws Exception {
        // Create
        HttpResponse<String> createdRes = send("POST", "/api/feed-templates", """
                {
                  "eventType": "invoice.created",
                  "template": "{{actor|title}} created {{subject}}",
                  "icon": "File",
                  "notable": false
                }
                """);
        assertThat(createdRes.statusCode()).isEqualTo(201);
        JsonNode created = jsonMapper.readTree(createdRes.body());
        long id = created.get("id").asLong();
        long version = created.get("version").asLong();

        // Duplicate -> 409
        HttpResponse<String> dupRes = send("POST", "/api/feed-templates", """
                {
                  "eventType": "invoice.created",
                  "template": "dup",
                  "icon": "File",
                  "notable": false
                }
                """);
        assertThat(dupRes.statusCode()).isEqualTo(409);

        // Existing feed line stays unchanged after template update
        insertFeedItem(101L, "2026-12-20 10:00:00.000", "2026-12-20 10:00:00.000",
                "billing", "invoice.created", "Asha", "u-1", "INV-1", "Asha created INV-1");

        // Update with current version -> 200
        HttpResponse<String> updatedRes = send("PUT", "/api/feed-templates/" + id, """
                {
                  "eventType": "invoice.created",
                  "template": "{{actor|title}} issued invoice {{subject}} for {{data.amount|money:data.currency}}",
                  "icon": "Receipt",
                  "notable": true,
                  "version": %d
                }
                """.formatted(version));
        assertThat(updatedRes.statusCode()).isEqualTo(200);
        JsonNode updated = jsonMapper.readTree(updatedRes.body());
        assertThat(updated.get("version").asLong()).isGreaterThan(version);

        // Existing feed line is untouched
        String existingText = jdbcTemplate.queryForObject(
                "SELECT rendered_text FROM feed_item WHERE event_id = 101", String.class);
        assertThat(existingText).isEqualTo("Asha created INV-1");

        // Stale version update -> 409
        HttpResponse<String> staleRes = send("PUT", "/api/feed-templates/" + id, """
                {
                  "eventType": "invoice.created",
                  "template": "stale",
                  "icon": "Receipt",
                  "notable": true,
                  "version": %d
                }
                """.formatted(version));
        assertThat(staleRes.statusCode()).isEqualTo(409);

        // Preview
        HttpResponse<String> previewRes = send("POST", "/api/feed-templates/" + id + "/preview", """
                {
                  "actor": "asha",
                  "subject": "INV-99",
                  "data": { "amount": 12000, "currency": "INR" }
                }
                """);
        assertThat(previewRes.statusCode()).isEqualTo(200);
        JsonNode preview = jsonMapper.readTree(previewRes.body());
        assertThat(preview.get("text").asString()).isEqualTo("Asha issued invoice INV-99 for \u20b912,000");
        assertThat(preview.get("icon").asString()).isEqualTo("Receipt");
        assertThat(preview.get("notable").asBoolean()).isTrue();

        // Get + List
        assertThat(send("GET", "/api/feed-templates/" + id, null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/feed-templates?page=0&size=10", null).statusCode()).isEqualTo(200);

        // Delete -> 204, then 404
        assertThat(send("DELETE", "/api/feed-templates/" + id, null).statusCode()).isEqualTo(204);
        assertThat(send("GET", "/api/feed-templates/" + id, null).statusCode()).isEqualTo(404);
    }

    @Test
    void feedKeysetPagingAcrossIdenticalTimestampsHasNoRepeatsOrSkips() throws Exception {
        String sameTs = "2026-12-20 10:00:00.000";
        for (int i = 1; i <= 5; i++) {
            insertFeedItem(i, sameTs, sameTs, "billing", "invoice.created", "Asha", "u-1", "INV-" + i, "line " + i);
        }

        List<Long> seenIds = new ArrayList<>();
        String cursor = null;
        do {
            String path = "/api/feed?limit=2" + (cursor != null ? "&cursor=" + enc(cursor) : "");
            HttpResponse<String> res = send("GET", path, null);
            assertThat(res.statusCode()).isEqualTo(200);
            JsonNode page = jsonMapper.readTree(res.body());
            for (JsonNode item : page.get("items")) {
                seenIds.add(item.get("id").asLong());
            }
            JsonNode next = page.get("nextCursor");
            cursor = (next == null || next.isNull()) ? null : next.asString();
        } while (cursor != null);

        assertThat(seenIds).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void feedFiltersRespectBoundsAndSeparateActorIdFromActor() throws Exception {
        // Row with actor_id set (must NOT match actor=Asha)
        insertFeedItem(1L, "2026-12-10 10:00:00.000", "2026-12-10 10:00:00.000",
                "billing", "invoice.created", "Asha", "u-1", "INV-1", "with id");
        // Row with only actor set (actor_id IS NULL)
        insertFeedItem(2L, "2026-12-11 10:00:00.000", "2026-12-11 10:00:00.000",
                "crm", "deal.won", "Asha", null, "D-1", "without id");
        // Boundary row exactly at `to` (must be excluded since `to` is exclusive)
        insertFeedItem(3L, "2026-12-12 10:00:00.000", "2026-12-12 10:00:00.000",
                "billing", "invoice.created", "Ravi", "u-2", "INV-2", "at upper bound");

        // actorId matches only event 1
        JsonNode byActorId = jsonMapper.readTree(send("GET", "/api/feed?actorId=u-1", null).body());
        assertThat(byActorId.get("items")).hasSize(1);
        assertThat(byActorId.get("items").get(0).get("eventId").asLong()).isEqualTo(1L);

        // actor matches only rows where actor_id IS NULL (event 2 only)
        JsonNode byActor = jsonMapper.readTree(send("GET", "/api/feed?actor=Asha", null).body());
        assertThat(byActor.get("items")).hasSize(1);
        assertThat(byActor.get("items").get(0).get("eventId").asLong()).isEqualTo(2L);

        // from inclusive, to exclusive
        String bounded = "/api/feed?from=" + enc("2026-12-10T10:00:00Z") + "&to=" + enc("2026-12-12T10:00:00Z");
        JsonNode boundRes = jsonMapper.readTree(send("GET", bounded, null).body());
        assertThat(boundRes.get("items")).hasSize(2);

        // Both actorId and actor -> 400
        assertThat(send("GET", "/api/feed?actorId=u-1&actor=Asha", null).statusCode()).isEqualTo(400);
        // Invalid cursor -> 400
        assertThat(send("GET", "/api/feed?cursor=bad!", null).statusCode()).isEqualTo(400);
        // Limit > 100 -> 400
        assertThat(send("GET", "/api/feed?limit=101", null).statusCode()).isEqualTo(400);
        // from >= to -> 400
        assertThat(send("GET", "/api/feed?from=" + enc("2026-12-12T10:00:00Z") + "&to=" + enc("2026-12-12T10:00:00Z"), null).statusCode()).isEqualTo(400);
    }

    @Test
    void updatesReturnFreshItemsImmediatelyWhileWatermarkLagsByFiveSeconds() throws Exception {
        String oldCreated = formatUtc(Instant.now().minusSeconds(60));
        String freshCreated = formatUtc(Instant.now());

        // Old baseline row
        insertFeedItem(1L, "2026-12-10 10:00:00.000", oldCreated, "billing", "invoice.created", "Asha", "u-1", "S-1", "base");
        long firstWatermark = jsonMapper.readTree(send("GET", "/api/feed", null).body()).get("watermark").asLong();
        assertThat(firstWatermark).isPositive();

        // Late event (older occurred_at) committed >5s ago
        insertFeedItem(2L, "2026-11-01 10:00:00.000", oldCreated, "billing", "invoice.created", "Asha", "u-1", "S-2", "late");
        // Fresh event (created now) -> returned immediately, NOT included in watermark
        insertFeedItem(3L, "2026-12-20 10:00:00.000", freshCreated, "billing", "invoice.created", "Asha", "u-1", "S-3", "fresh");

        JsonNode updates = jsonMapper.readTree(send("GET", "/api/feed/updates?since=" + firstWatermark, null).body());
        assertThat(updates.get("items")).hasSize(2);
        long lateItemId = updates.get("items").get(0).get("id").asLong();
        long freshItemId = updates.get("items").get(1).get("id").asLong();
        assertThat(updates.get("items").get(0).get("eventId").asLong()).isEqualTo(2L);
        assertThat(updates.get("items").get(1).get("eventId").asLong()).isEqualTo(3L);
        assertThat(updates.get("watermark").asLong()).isEqualTo(lateItemId).isLessThan(freshItemId);
        assertThat(updates.get("hasMore").asBoolean()).isFalse();
    }

    @Test
    void updatesPagingWithLimitAndHasMoreMovesForwardAndCannotLoop() throws Exception {
        String freshCreated = formatUtc(Instant.now());
        for (int i = 1; i <= 5; i++) {
            insertFeedItem(i, "2026-12-20 10:00:00.000", freshCreated,
                    "billing", "invoice.created", "Asha", "u-1", "S-" + i, "fresh " + i);
        }

        long since = 0L;
        List<Long> seenEventIds = new ArrayList<>();
        int pages = 0;
        boolean hasMore;
        do {
            JsonNode res = jsonMapper.readTree(send("GET", "/api/feed/updates?since=" + since + "&limit=2", null).body());
            for (JsonNode item : res.get("items")) {
                seenEventIds.add(item.get("eventId").asLong());
            }
            hasMore = res.get("hasMore").asBoolean();
            long nextWatermark = res.get("watermark").asLong();
            if (hasMore) {
                assertThat(nextWatermark).isGreaterThan(since);
            } else {
                // Safe watermark lags behind fresh rows (0 here since all rows are <5s old)
                assertThat(nextWatermark).isZero();
            }
            since = nextWatermark;
            pages++;
            assertThat(pages).isLessThanOrEqualTo(5);
        } while (hasMore);

        assertThat(pages).isEqualTo(3);
        assertThat(seenEventIds).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void facetsTellCallersWhetherToUseActorIdOrActor() throws Exception {
        jdbcTemplate.update("INSERT INTO feed_facet (kind, value, label) VALUES ('type', 'invoice.created', NULL)");
        jdbcTemplate.update("INSERT INTO feed_facet (kind, value, label) VALUES ('source', 'billing', NULL)");
        jdbcTemplate.update("INSERT INTO feed_facet (kind, value, label) VALUES ('actor_id', 'u-1', 'Asha')");
        jdbcTemplate.update("INSERT INTO feed_facet (kind, value, label) VALUES ('actor', 'Ravi', 'Ravi')");

        HttpResponse<String> res = send("GET", "/api/feed/facets", null);
        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode json = jsonMapper.readTree(res.body());
        assertThat(json.get("types").get(0).asString()).isEqualTo("invoice.created");
        assertThat(json.get("sources").get(0).asString()).isEqualTo("billing");
        assertThat(json.get("actors")).hasSize(2);
        assertThat(json.get("actors").get(0).get("kind").asString()).isEqualTo("actor");
        assertThat(json.get("actors").get(1).get("kind").asString()).isEqualTo("actor_id");
    }

    @Test
    void statementCountDoesNotGrowWithPageSize() throws Exception {
        for (int i = 1; i <= 10; i++) {
            insertFeedItem(i, "2026-12-20 10:00:00.000", "2026-12-20 10:00:00.000",
                    "billing", "invoice.created", "Asha", "u-1", "INV-" + i, "line " + i);
            send("POST", "/api/feed-templates", """
                    { "eventType": "type.event_%d", "template": "t %d", "icon": "File", "notable": false }
                    """.formatted(i, i));
        }

        // Feed query count constant: 1 watermark + 1 page query
        clearInvocations(namedParameterJdbcTemplate);
        assertThat(send("GET", "/api/feed?limit=1", null).statusCode()).isEqualTo(200);
        verify(namedParameterJdbcTemplate, times(2)).query(
                anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.<RowMapper<Object>>any());

        clearInvocations(namedParameterJdbcTemplate);
        assertThat(send("GET", "/api/feed?limit=10", null).statusCode()).isEqualTo(200);
        verify(namedParameterJdbcTemplate, times(2)).query(
                anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.<RowMapper<Object>>any());

        // Template list Hibernate prepared statements constant regardless of page size
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        assertThat(send("GET", "/api/feed-templates?page=0&size=1", null).statusCode()).isEqualTo(200);
        long statementsForOne = stats.getPrepareStatementCount();

        stats.clear();
        assertThat(send("GET", "/api/feed-templates?page=0&size=10", null).statusCode()).isEqualTo(200);
        long statementsForTen = stats.getPrepareStatementCount();

        assertThat(statementsForTen).isEqualTo(statementsForOne);
    }

    @Test
    void draftTemplatePreviewValidatesAndSavesNothing() throws Exception {
        HttpResponse<String> ok = send("POST", "/api/feed-templates/preview", """
                {
                  "eventType": "invoice.paid",
                  "template": "{{actor|title}} paid {{subject}} ({{data.amount|money:data.currency}})",
                  "icon": "Card",
                  "notable": true,
                  "sample": {
                    "source": "billing",
                    "type": "invoice.paid",
                    "occurredAt": "2026-12-26T10:00:00+05:30",
                    "actor": "asha rao",
                    "subject": "Acme",
                    "data": { "amount": 12000, "currency": "INR" }
                  }
                }
                """);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode json = jsonMapper.readTree(ok.body());
        assertThat(json.get("text").asString()).isEqualTo("Asha Rao paid Acme (\u20b912,000)");
        assertThat(json.get("icon").asString()).isEqualTo("Card");
        assertThat(json.get("notable").asBoolean()).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM feed_template", Integer.class)).isZero();

        // Missing template -> 400
        assertThat(send("POST", "/api/feed-templates/preview", """
                { "template": "   ", "notable": false, "sample": {} }
                """).statusCode()).isEqualTo(400);

        // Missing sample -> 400
        assertThat(send("POST", "/api/feed-templates/preview", """
                { "template": "{{actor}}", "notable": false }
                """).statusCode()).isEqualTo(400);

        // Invalid eventType -> 400
        assertThat(send("POST", "/api/feed-templates/preview", """
                { "eventType": "BadType", "template": "{{actor}}", "notable": false, "sample": {} }
                """).statusCode()).isEqualTo(400);

        // Invalid sample.data (array) -> 400
        assertThat(send("POST", "/api/feed-templates/preview", """
                { "template": "{{actor}}", "notable": false, "sample": { "data": [1, 2] } }
                """).statusCode()).isEqualTo(400);

        // Invalid sample.occurredAt -> 400
        assertThat(send("POST", "/api/feed-templates/preview", """
                { "template": "{{actor}}", "notable": false, "sample": { "occurredAt": "not-a-date" } }
                """).statusCode()).isEqualTo(400);
    }

    private void insertFeedItem(
            long eventId,
            String occurredAt,
            String createdAt,
            String source,
            String type,
            String actor,
            String actorId,
            String subject,
            String renderedText
    ) {
        jdbcTemplate.update(
                """
                INSERT INTO feed_item (
                    occurred_at, event_id, source, type, actor, actor_id,
                    subject, rendered_text, icon, notable, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'File', false, ?)
                """,
                occurredAt, eventId, source, type, actor, actorId, subject, renderedText, createdAt
        );
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Authorization", "Bearer " + TestJwtHelper.adminToken());
            if (body != null) {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String formatUtc(Instant instant) {
        LocalDateTime ldt = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        return ldt.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
    }
}
