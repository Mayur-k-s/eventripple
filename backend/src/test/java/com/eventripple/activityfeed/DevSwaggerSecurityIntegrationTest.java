package com.eventripple.activityfeed;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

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
@ActiveProfiles("dev")
@Testcontainers
class DevSwaggerSecurityIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4.4.2-management");

    @LocalServerPort
    private int port;

    @Test
    void swaggerAndOpenApiDocsAreOpenInDevWithBearerScheme() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> ui = client.send(
                    HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/swagger-ui/index.html")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(ui.statusCode()).isEqualTo(200);

            HttpResponse<String> docs = client.send(
                    HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/v3/api-docs")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(docs.statusCode()).isEqualTo(200);
            assertThat(docs.body()).contains("\"bearerAuth\"");
        }
    }
}
