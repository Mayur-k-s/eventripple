package com.eventripple.activityfeed.auth;

import com.eventripple.activityfeed.auth.service.AuthRateLimitService;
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
import java.time.Duration;
import java.time.Instant;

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
                "ADMIN_BOOTSTRAP_EMAIL=root-admin@eventripple.test",
                "ADMIN_BOOTSTRAP_NAME=Root Admin",
                "ADMIN_BOOTSTRAP_PASSWORD=bootstrap-admin-pass-1",
                "AUTH_RATE_LIMIT_MAX=5",
                "AUTH_RATE_LIMIT_WINDOW_SECONDS=60"
        }
)
@Testcontainers
class AuthIntegrationTest {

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
    private AuthRateLimitService rateLimitService;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void resetUsers() {
        jdbcTemplate.update("DELETE FROM app_user WHERE email <> 'root-admin@eventripple.test'");
        rateLimitService.reset("login-ip:127.0.0.1");
        rateLimitService.reset("register:127.0.0.1");
    }

    @Test
    void bootstrapAdminCanLoginAndReceives1HourJwt() throws Exception {
        HttpResponse<String> res = post("/api/auth/login", """
                { "email": "root-admin@eventripple.test", "password": "bootstrap-admin-pass-1" }
                """, null);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).doesNotContain("bootstrap-admin-pass-1").doesNotContain("passwordHash");
        JsonNode json = jsonMapper.readTree(res.body());
        assertThat(json.get("user").get("role").asString()).isEqualTo("ADMIN");
        assertThat(json.get("user").get("displayName").asString()).isEqualTo("Root Admin");
        Instant expiresAt = Instant.parse(json.get("expiresAt").asString());
        assertThat(Duration.between(Instant.now(), expiresAt).getSeconds()).isBetween(3500L, 3605L);

        String token = json.get("accessToken").asString();
        assertThat(get("/api/auth/me", token).statusCode()).isEqualTo(200);
        assertThat(get("/api/failed-events", token).statusCode()).isEqualTo(200);
    }

    @Test
    void registerIgnoresRoleEscalationBlocksDuplicatesAndValidatesPasswordBytes() throws Exception {
        // Attempt role escalation to ADMIN -> ignored, created as USER.
        HttpResponse<String> reg = post("/api/auth/register", """
                {
                  "email": "asha@eventripple.test",
                  "displayName": "Asha Rao",
                  "password": "safe-password-1",
                  "role": "ADMIN",
                  "roles": ["ADMIN"]
                }
                """, null);
        assertThat(reg.statusCode()).isEqualTo(201);
        assertThat(reg.body()).doesNotContain("safe-password-1").doesNotContain("passwordHash");
        JsonNode regJson = jsonMapper.readTree(reg.body());
        assertThat(regJson.get("user").get("role").asString()).isEqualTo("USER");

        String userToken = regJson.get("accessToken").asString();
        assertThat(get("/api/feed", userToken).statusCode()).isEqualTo(200);
        assertThat(get("/api/failed-events", userToken).statusCode()).isEqualTo(403);

        // Duplicate email -> 409.
        HttpResponse<String> dup = post("/api/auth/register", """
                { "email": "ASHA@eventripple.test", "displayName": "Asha Dup", "password": "safe-password-1" }
                """, null);
        assertThat(dup.statusCode()).isEqualTo(409);

        // Password < 8 bytes and > 72 bytes -> 400.
        assertThat(post("/api/auth/register", """
                { "email": "s1@eventripple.test", "displayName": "Short", "password": "short" }
                """, null).statusCode()).isEqualTo(400);
        String tooLong = "a".repeat(73);
        assertThat(post("/api/auth/register",
                "{\"email\":\"s2@eventripple.test\",\"displayName\":\"Long\",\"password\":\"" + tooLong + "\"}",
                null).statusCode()).isEqualTo(400);
    }

    @Test
    void loginReturnsIdenticalErrorAndRateLimitsWith429() throws Exception {
        HttpResponse<String> unknown = post("/api/auth/login", """
                { "email": "nobody@eventripple.test", "password": "wrong-password-1" }
                """, null);
        HttpResponse<String> wrongPw = post("/api/auth/login", """
                { "email": "root-admin@eventripple.test", "password": "wrong-password-1" }
                """, null);

        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(wrongPw.statusCode()).isEqualTo(401);
        assertThat(jsonMapper.readTree(unknown.body()).get("message").asString())
                .isEqualTo(jsonMapper.readTree(wrongPw.body()).get("message").asString());

        // Exhaust remaining 3 attempts (5 max per 60s window).
        for (int i = 0; i < 3; i++) {
            assertThat(post("/api/auth/login", """
                    { "email": "nobody@eventripple.test", "password": "wrong-password-1" }
                    """, null).statusCode()).isEqualTo(401);
        }

        HttpResponse<String> limited = post("/api/auth/login", """
                { "email": "root-admin@eventripple.test", "password": "bootstrap-admin-pass-1" }
                """, null);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (token != null) {
                b.header("Authorization", "Bearer " + token);
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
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
