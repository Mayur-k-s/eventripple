package com.eventripple.producer.outbox.service;

import com.eventripple.producer.client.AggregatorClient;
import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.outbox.repository.ProducerOutboxRepository;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.config.import=classpath:producer-defaults.yml",
                "producer.source=billing",
                "producer.service-token=test-service-token-secret",
                "producer.sender-enabled=false",
                "producer.base-backoff-seconds=1",
                "producer.max-backoff-seconds=5",
                "producer.lease-seconds=60"
        }
)
@Testcontainers
class ProducerOutboxIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    static WireMockServer wireMock;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private ProducerOutboxRepository outboxRepository;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private CookieManager cookieManager;
    private HttpClient httpClient;
    private String csrfToken;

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
    void cleanTables() throws Exception {
        wireMock.resetAll();
        jdbcTemplate.update("DELETE FROM producer_outbox");
        jdbcTemplate.update("DELETE FROM business_record");

        cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        httpClient = HttpClient.newBuilder().cookieHandler(cookieManager).build();
        csrfToken = fetchCsrf();
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM producer_user WHERE email = ?", Integer.class, "outbox-test@example.com");
        if (existing == null || existing == 0) {
            registerTestUser("outbox-test@example.com", "Asha", "StrongPass123!");
        } else {
            loginTestUser("outbox-test@example.com", "StrongPass123!");
        }
    }

    @Test
    void createRecordWritesRecordAndOutboxWithExactBigDecimalAndStableEventId() throws Exception {
        HttpResponse<String> res = postRecord("""
                {
                  "type": "invoice.created",
                  "actor": "Asha",
                  "actorId": "u-1",
                  "subject": "INV-101",
                  "data": { "amount": 123456789.1234, "currency": "USD" }
                }
                """);
        assertThat(res.statusCode()).isEqualTo(201);
        JsonNode created = jsonMapper.readTree(res.body());
        String eventId = created.get("eventId").asString();
        assertThat(eventId).startsWith("billing-");
        assertThat(created.get("status").asString()).isEqualTo("PENDING");

        String outboxPayload = jdbcTemplate.queryForObject(
                "SELECT payload FROM producer_outbox WHERE event_id = ?", String.class, eventId
        );
        assertThat(outboxPayload).contains("123456789.1234");
        assertThat(count("business_record")).isEqualTo(1);
        assertThat(count("producer_outbox")).isEqualTo(1);
    }

    @Test
    void failedOutboxInsertRollsBackBusinessRecord() throws Exception {
        doThrow(new RuntimeException("Simulated outbox failure"))
                .when(outboxRepository).saveAndFlush(any());
        try {
            HttpResponse<String> res = postRecord("""
                    {
                      "type": "invoice.created",
                      "subject": "INV-RB"
                    }
                    """);
            assertThat(res.statusCode()).isEqualTo(500);
            assertThat(count("business_record")).isZero();
            assertThat(count("producer_outbox")).isZero();
        } finally {
            reset(outboxRepository);
        }
    }

    @Test
    void aggregatorDownThenUpRetriesAndEventuallySucceeds() throws Exception {
        ProducerOutboxSender sender = createSender(wireMock.baseUrl(), "test-service-token-secret");
        String eventId = createRecordAndGetEventId("INV-RETRY");

        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(sender.sendDueBatch()).isZero();

        Map<String, Object> row1 = outboxRow(eventId);
        assertThat(row1.get("status")).isEqualTo("PENDING");
        assertThat(row1.get("attempts")).isEqualTo(1);

        // Bring aggregator up and make row due immediately.
        makeDue(eventId);
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .withHeader("Authorization", equalTo("Bearer test-service-token-secret"))
                .withRequestBody(matchingJsonPath("$.id", equalTo(eventId)))
                .willReturn(aResponse().withStatus(202).withBody("{\"eventId\":1,\"status\":\"RECEIVED\"}")));

        assertThat(sender.sendDueBatch()).isEqualTo(1);
        Map<String, Object> row2 = outboxRow(eventId);
        assertThat(row2.get("status")).isEqualTo("SENT");
        assertThat(row2.get("attempts")).isEqualTo(2);
        assertThat(row2.get("sent_at")).isNotNull();
    }

    @Test
    void lostReplyResendsExactSameStableEventId() throws Exception {
        ProducerOutboxSender sender = createSender(wireMock.baseUrl(), "test-service-token-secret");
        String eventId = createRecordAndGetEventId("INV-LOST");

        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThat(sender.sendDueBatch()).isZero();
        assertThat(outboxRow(eventId).get("status")).isEqualTo("PENDING");

        makeDue(eventId);
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(202)));
        assertThat(sender.sendDueBatch()).isEqualTo(1);

        wireMock.verify(2, postRequestedFor(urlEqualTo("/api/events"))
                .withRequestBody(matchingJsonPath("$.id", equalTo(eventId))));
    }

    @Test
    void marksFailedImmediatelyOnlyOn400And403And413() throws Exception {
        ProducerOutboxSender sender = createSender(wireMock.baseUrl(), "test-service-token-secret");

        for (int status : List.of(400, 403, 413)) {
            wireMock.resetAll();
            wireMock.stubFor(post(urlEqualTo("/api/events"))
                    .willReturn(aResponse().withStatus(status)));
            String eventId = createRecordAndGetEventId("INV-" + status);
            assertThat(sender.sendDueBatch()).isZero();
            Map<String, Object> row = outboxRow(eventId);
            assertThat(row.get("status")).isEqualTo("FAILED");
            assertThat(row.get("attempts")).isEqualTo(1);
            assertThat(String.valueOf(row.get("last_error"))).contains("HTTP " + status);
        }
    }

    @Test
    void keepsRetryingIndefinitelyOn401And429WithRetryAfterAndUnexpectedStatus() throws Exception {
        ProducerOutboxSender sender = createSender(wireMock.baseUrl(), "super-secret-jwt-value");

        // Repeated 401 stays PENDING (never FAILED) and never leaks token into last_error.
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(401)));
        String e401 = createRecordAndGetEventId("INV-401");
        for (int i = 1; i <= 3; i++) {
            makeDue(e401);
            assertThat(sender.sendDueBatch()).isZero();
        }
        Map<String, Object> row401 = outboxRow(e401);
        assertThat(row401.get("status")).isEqualTo("PENDING");
        assertThat(row401.get("attempts")).isEqualTo(3);
        assertThat(String.valueOf(row401.get("last_error"))).doesNotContain("super-secret-jwt-value");

        // Mark 401 row far in future so next checks target new rows cleanly.
        jdbcTemplate.update(
                "UPDATE producer_outbox SET next_attempt_at = ? WHERE event_id = ?",
                LocalDateTime.ofInstant(clock.instant().plusSeconds(3600), ZoneOffset.UTC),
                e401
        );

        // 429 honours Retry-After header.
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "42")));
        String e429 = createRecordAndGetEventId("INV-429");
        Instant before = clock.instant();
        assertThat(sender.sendDueBatch()).isZero();
        Map<String, Object> row429 = outboxRow(e429);
        assertThat(row429.get("status")).isEqualTo("PENDING");
        LocalDateTime nextAt = (LocalDateTime) row429.get("next_attempt_at");
        assertThat(Duration.between(before, nextAt.toInstant(ZoneOffset.UTC)).getSeconds())
                .isBetween(38L, 45L);

        // Unexpected 418 stays retryable (PENDING).
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/api/events"))
                .willReturn(aResponse().withStatus(418)));
        String e418 = createRecordAndGetEventId("INV-418");
        assertThat(sender.sendDueBatch()).isZero();
        assertThat(outboxRow(e418).get("status")).isEqualTo("PENDING");
    }

    @Test
    void httpCallRunsOutsideDbTxAndConcurrentClaimersTakeDistinctRows() throws Exception {
        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        ProducerProperties props = baseProps(wireMock.baseUrl(), "test-service-token-secret");
        props.setBatchSize(1);
        AggregatorClient checkingClient = new AggregatorClient(props, clock, JsonMapper.builder().build()) {
            @Override
            public SendOutcome postEvent(String payloadJson) {
                txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                return new Sent(202);
            }
        };
        ProducerOutboxSender sender = new ProducerOutboxSender(
                jdbcTemplate, checkingClient, props, clock, transactionManager
        );

        createRecordAndGetEventId("INV-TX-1");
        assertThat(sender.sendDueBatch()).isEqualTo(1);
        assertThat(txActiveDuringCall.get()).isFalse();

        // Two concurrent claimers on 2 rows -> each claims a distinct row via SKIP LOCKED.
        createRecordAndGetEventId("INV-RACE-1");
        createRecordAndGetEventId("INV-RACE-2");
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<List<ProducerOutboxSender.ClaimedOutbox>> f1 = pool.submit(() -> {
                start.await();
                return sender.claimDueBatch();
            });
            Future<List<ProducerOutboxSender.ClaimedOutbox>> f2 = pool.submit(() -> {
                start.await();
                return sender.claimDueBatch();
            });
            start.countDown();
            List<ProducerOutboxSender.ClaimedOutbox> c1 = f1.get();
            List<ProducerOutboxSender.ClaimedOutbox> c2 = f2.get();
            assertThat(c1).hasSize(1);
            assertThat(c2).hasSize(1);
            assertThat(c1.get(0).id()).isNotEqualTo(c2.get(0).id());
        }
    }

    private ProducerOutboxSender createSender(String baseUrl, String token) {
        ProducerProperties props = baseProps(baseUrl, token);
        AggregatorClient client = new AggregatorClient(props, clock, JsonMapper.builder().build());
        return new ProducerOutboxSender(jdbcTemplate, client, props, clock, transactionManager);
    }

    private ProducerProperties baseProps(String baseUrl, String token) {
        ProducerProperties props = new ProducerProperties();
        props.setSource("billing");
        props.setAggregatorUrl(baseUrl);
        props.setServiceToken(token);
        props.setBatchSize(5);
        props.setConnectTimeoutMs(2000);
        props.setReadTimeoutMs(3000);
        props.setLeaseSeconds(60);
        props.setBaseBackoffSeconds(1);
        props.setMaxBackoffSeconds(5);
        props.validate();
        return props;
    }

    private String createRecordAndGetEventId(String subject) throws Exception {
        HttpResponse<String> res = postRecord("""
                {
                  "type": "invoice.created",
                  "actor": "Asha",
                  "subject": "%s",
                  "data": { "amount": 42.50, "currency": "USD" }
                }
                """.formatted(subject));
        assertThat(res.statusCode()).isEqualTo(201);
        String eventId = jsonMapper.readTree(res.body()).get("eventId").asString();
        makeDue(eventId);
        return eventId;
    }

    private void makeDue(String eventId) {
        jdbcTemplate.update(
                "UPDATE producer_outbox SET next_attempt_at = ? WHERE event_id = ?",
                LocalDateTime.ofInstant(clock.instant().minusSeconds(1), ZoneOffset.UTC),
                eventId
        );
    }

    private Map<String, Object> outboxRow(String eventId) {
        return jdbcTemplate.queryForMap(
                "SELECT status, attempts, next_attempt_at, last_error, sent_at FROM producer_outbox WHERE event_id = ?",
                eventId
        );
    }

    private int count(String table) {
        Integer value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }

    private String fetchCsrf() throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/auth/csrf"))
                .GET()
                .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        return jsonMapper.readTree(res.body()).get("token").asString();
    }

    private void registerTestUser(String email, String displayName, String password) throws Exception {
        String body = """
                { "email": "%s", "displayName": "%s", "password": "%s" }
                """.formatted(email, displayName, password);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/auth/register"))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(201);
        for (HttpCookie cookie : cookieManager.getCookieStore().getCookies()) {
            if ("XSRF-BILLING".equals(cookie.getName())) {
                csrfToken = cookie.getValue();
            }
        }
    }

    private void loginTestUser(String email, String password) throws Exception {
        String body = """
                { "email": "%s", "password": "%s" }
                """.formatted(email, password);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        for (HttpCookie cookie : cookieManager.getCookieStore().getCookies()) {
            if ("XSRF-BILLING".equals(cookie.getName())) {
                csrfToken = cookie.getValue();
            }
        }
    }

    private HttpResponse<String> postRecord(String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/records"))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }
}
