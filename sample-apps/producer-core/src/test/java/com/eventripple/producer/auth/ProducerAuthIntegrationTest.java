package com.eventripple.producer.auth;

import com.eventripple.producer.auth.dto.LoginRequest;
import com.eventripple.producer.auth.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.config.import=classpath:producer-defaults.yml",
                "server.servlet.session.cookie.name=ER_BILLING_SESSION",
                "producer.source=billing",
                "producer.service-token=test-service-token-secret",
                "producer.sender-enabled=false"
        }
)
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProducerAuthIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM producer_outbox");
        jdbcTemplate.update("DELETE FROM business_record");
        jdbcTemplate.update("DELETE FROM producer_user");
    }

    @Test
    @Order(1)
    void protectsRecordsAndOutboxAndEnforcesCsrfAndSessionFlags() throws Exception {
        SessionClient client = new SessionClient();

        // Fetch CSRF token on a completely fresh client and verify SameSite=Strict cookie.
        String csrf = client.fetchCsrf();
        assertThat(csrf).isNotBlank();
        assertThat(client.lastSetCookies).anySatisfy(c ->
                assertThat(c).startsWith("XSRF-BILLING=").containsIgnoringCase("SameSite=Strict"));

        // Unauthenticated requests return JSON 401.
        HttpResponse<String> unauthRecords = client.get("/api/records");
        assertThat(unauthRecords.statusCode()).isEqualTo(401);
        assertThat(unauthRecords.body()).contains("UNAUTHORIZED");
        assertThat(client.get("/api/outbox").statusCode()).isEqualTo(401);

        // Missing CSRF token header returns 403.
        HttpResponse<String> noCsrf = client.rawPost("/api/auth/register", """
                {"email":"csrf@example.com","displayName":"Csrf","password":"Password123!"}
                """, null);
        assertThat(noCsrf.statusCode()).isEqualTo(403);
        assertThat(noCsrf.body()).contains("CSRF");

        // Register creates user and sets HttpOnly + SameSite=Strict session cookie.
        HttpResponse<String> registered = client.post("/api/auth/register", """
                {"email":"asha@example.com","displayName":"Asha","password":"Password123!"}
                """, csrf);
        assertThat(registered.statusCode()).isEqualTo(201);
        assertThat(registered.body()).doesNotContain("Password123!");
        assertThat(registered.body()).doesNotContain("passwordHash");
        List<String> regCookies = registered.headers().allValues("Set-Cookie");
        assertThat(regCookies).anySatisfy(c ->
                assertThat(c)
                        .startsWith("ER_BILLING_SESSION=")
                        .containsIgnoringCase("HttpOnly")
                        .containsIgnoringCase("SameSite=Strict"));

        // Password policy rejects < 8 bytes and > 72 UTF-8 bytes.
        HttpResponse<String> tooShort = client.post("/api/auth/register", """
                {"email":"short@example.com","displayName":"Short","password":"short"}
                """, csrf);
        assertThat(tooShort.statusCode()).isEqualTo(400);

        String longEmoji = "\uD83D\uDE00".repeat(19); // 76 UTF-8 bytes
        HttpResponse<String> tooLong = client.post("/api/auth/register",
                "{\"email\":\"long@example.com\",\"displayName\":\"Long\",\"password\":\"" + longEmoji + "\"}",
                csrf);
        assertThat(tooLong.statusCode()).isEqualTo(400);

        // Duplicate account returns 409.
        HttpResponse<String> dup = client.post("/api/auth/register", """
                {"email":"ASHA@example.com","displayName":"Asha Dup","password":"Password123!"}
                """, csrf);
        assertThat(dup.statusCode()).isEqualTo(409);

        // Default actor falls back to signed-in displayName when actor is omitted/blank.
        HttpResponse<String> recordRes = client.post("/api/records", """
                {"type":"invoice.created","subject":"INV-AUTH-1","data":{"amount":100,"currency":"INR"}}
                """, csrf);
        assertThat(recordRes.statusCode()).withFailMessage("POST /api/records body=%s", recordRes.body()).isEqualTo(201);
        var records = client.get("/api/records");
        assertThat(records.statusCode()).isEqualTo(200);
        assertThat(records.body()).contains("INV-AUTH-1").contains("\"actor\":\"Asha\"");

        // /api/auth/me works while signed in.
        HttpResponse<String> me = client.get("/api/auth/me");
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(jsonMapper.readTree(me.body()).get("displayName").asString()).isEqualTo("Asha");

        // Logout invalidates the session.
        HttpResponse<String> logout = client.post("/api/auth/logout", "{}", csrf);
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(client.get("/api/records").statusCode()).isEqualTo(401);
        assertThat(client.get("/api/auth/me").statusCode()).isEqualTo(401);

        // Wrong password and unknown user return identical 401 message.
        csrf = client.fetchCsrf();
        HttpResponse<String> wrongPw = client.post("/api/auth/login", """
                {"email":"asha@example.com","password":"WrongPassword1!"}
                """, csrf);
        HttpResponse<String> unknownEmail = client.post("/api/auth/login", """
                {"email":"missing@example.com","password":"WrongPassword1!"}
                """, csrf);
        assertThat(wrongPw.statusCode()).isEqualTo(401);
        assertThat(unknownEmail.statusCode()).isEqualTo(401);
        JsonNode wrongNode = jsonMapper.readTree(wrongPw.body());
        JsonNode unknownNode = jsonMapper.readTree(unknownEmail.body());
        assertThat(wrongNode.get("message").asString()).isEqualTo("Invalid email or password.");
        assertThat(unknownNode.get("message").asString()).isEqualTo(wrongNode.get("message").asString());

        // DTO toString never exposes passwords.
        assertThat(new RegisterRequest("a@b.com", "A", "SuperSecret123!").toString())
                .doesNotContain("SuperSecret123!");
        assertThat(new LoginRequest("a@b.com", "SuperSecret123!").toString())
                .doesNotContain("SuperSecret123!");
    }

    @Test
    @Order(2)
    void rateLimitsRepeatedFailedLoginsAndRegistrations() throws Exception {
        SessionClient client = new SessionClient();
        String csrf = client.fetchCsrf();

        // Trigger 429 on login after 5 failures (using isolated email so other tests don't collide).
        HttpResponse<String> lastLogin = null;
        for (int i = 0; i < 6; i++) {
            lastLogin = client.post("/api/auth/login", """
                    {"email":"ratelimit-login@example.com","password":"WrongPassword1!"}
                    """, csrf);
        }
        assertThat(lastLogin).isNotNull();
        assertThat(lastLogin.statusCode()).isEqualTo(429);
        assertThat(lastLogin.headers().firstValue("Retry-After")).isPresent();

        // Trigger 429 on register after 5 attempts (this test runs once per Spring context).
        HttpResponse<String> lastReg = null;
        for (int i = 0; i < 6; i++) {
            lastReg = client.post("/api/auth/register", """
                    {"email":"rl-%d@example.com","displayName":"RL","password":"Password123!"}
                    """.formatted(i), csrf);
        }
        assertThat(lastReg).isNotNull();
        assertThat(lastReg.statusCode()).isEqualTo(429);
        assertThat(lastReg.headers().firstValue("Retry-After")).isPresent();
    }

    private class SessionClient {
        private final CookieManager cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient httpClient = HttpClient.newBuilder().cookieHandler(cookieManager).build();
        List<String> lastSetCookies = List.of();

        String fetchCsrf() throws Exception {
            HttpResponse<String> res = get("/api/auth/csrf");
            assertThat(res.statusCode()).isEqualTo(200);
            lastSetCookies = res.headers().allValues("Set-Cookie");
            return jsonMapper.readTree(res.body()).get("token").asString();
        }

        HttpResponse<String> get(String path) throws Exception {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .GET()
                    .build();
            return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String body, String csrfToken) throws Exception {
            return rawPost(path, body, csrfToken);
        }

        HttpResponse<String> rawPost(String path, String body, String csrfToken) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (csrfToken != null) {
                builder.header("X-XSRF-TOKEN", csrfToken);
            }
            return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
