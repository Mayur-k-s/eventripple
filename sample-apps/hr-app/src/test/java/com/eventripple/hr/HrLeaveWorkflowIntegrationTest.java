package com.eventripple.hr;

import com.eventripple.hr.role.service.HrRoleService;
import com.eventripple.producer.auth.entity.ProducerUser;
import com.eventripple.producer.auth.repository.ProducerUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "HR_DB_PASSWORD=test-db-password",
                "HR_SERVICE_TOKEN=test-service-token-secret",
                "producer.sender-enabled=false",
                "hr.bootstrap-approver.email=approver1@example.com",
                "hr.bootstrap-approver.name=Asha Approver",
                "hr.bootstrap-approver.password=ApproverPass123!"
        }
)
@Testcontainers
class HrLeaveWorkflowIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4.13.1");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ProducerUserRepository userRepository;

    @Autowired
    private HrRoleService roleService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void cleanWorkflowTables() {
        jdbcTemplate.update("DELETE FROM leave_request");
        jdbcTemplate.update("DELETE FROM producer_outbox");
        jdbcTemplate.update("DELETE FROM business_record");
    }

    @Test
    void enforcesRolesServerDerivedActorSelfApprovalBanAndStateTransitions() throws Exception {
        // Ensure a second HR admin exists for testing approval of approver1's own request.
        ensureUserWithRole("approver2@example.com", "Rohan Admin", "ApproverPass123!", true);

        SessionClient anon = new SessionClient();
        assertThat(anon.get("/api/hr/me").statusCode()).isEqualTo(401);
        assertThat(anon.get("/api/leave-requests").statusCode()).isEqualTo(401);

        // Employee 1 self-registers -> always EMPLOYEE role.
        SessionClient emp1 = new SessionClient();
        emp1.register("emp1@example.com", "Priya Emp", "EmployeePass123!");
        JsonNode emp1Me = jsonMapper.readTree(emp1.get("/api/hr/me").body());
        assertThat(emp1Me.get("role").asString()).isEqualTo("EMPLOYEE");

        // Direct /api/records and /api/outbox are blocked on hr-app (no RBAC bypass).
        assertThat(emp1.post("/api/records", """
                {"type":"leave.approved","actor":"Fake Boss","subject":"Priya Emp","data":{"days":5}}
                """).statusCode()).isEqualTo(403);
        assertThat(emp1.get("/api/records").statusCode()).isEqualTo(403);
        assertThat(emp1.get("/api/outbox").statusCode()).isEqualTo(403);

        // Two separate leave requests for the SAME employee stay distinct with unique IDs.
        HttpResponse<String> req1Res = emp1.post("/api/leave-requests", """
                {"employeeName":"Priya Nair","days":2,"leaveType":"Annual","actor":"Spoofed Name"}
                """);
        assertThat(req1Res.statusCode()).isEqualTo(201);
        JsonNode req1 = jsonMapper.readTree(req1Res.body());
        long req1Id = req1.get("id").asLong();
        assertThat(req1.get("status").asString()).isEqualTo("PENDING");
        assertThat(req1.get("requestedByName").asString()).isEqualTo("Priya Emp");

        HttpResponse<String> req2Res = emp1.post("/api/leave-requests", """
                {"employeeName":"Priya Nair","days":1,"leaveType":"Sick"}
                """);
        assertThat(req2Res.statusCode()).isEqualTo(201);
        long req2Id = jsonMapper.readTree(req2Res.body()).get("id").asLong();
        assertThat(req2Id).isNotEqualTo(req1Id);

        // Server-derived actor written to business_record (ignores spoofed client actor).
        String storedActor = jdbcTemplate.queryForObject(
                "SELECT actor FROM business_record WHERE subject = 'Priya Nair' ORDER BY id ASC LIMIT 1",
                String.class
        );
        assertThat(storedActor).isEqualTo("Priya Emp");

        // Employee cannot approve or reject -> 403.
        assertThat(emp1.post("/api/leave-requests/" + req1Id + "/approve", "{}").statusCode()).isEqualTo(403);
        assertThat(emp1.post("/api/leave-requests/" + req1Id + "/reject", "{}").statusCode()).isEqualTo(403);

        // Employee 2 cannot see Employee 1's requests (privacy).
        SessionClient emp2 = new SessionClient();
        emp2.register("emp2@example.com", "Kiran Emp", "EmployeePass123!");
        JsonNode emp2List = jsonMapper.readTree(emp2.get("/api/leave-requests").body());
        assertThat(emp2List).isEmpty();

        // Bootstrapped HR_ADMIN can see all requests, approve req1, and reject req2.
        SessionClient approver1 = new SessionClient();
        approver1.login("approver1@example.com", "ApproverPass123!");
        JsonNode approver1Me = jsonMapper.readTree(approver1.get("/api/hr/me").body());
        assertThat(approver1Me.get("role").asString()).isEqualTo("HR_ADMIN");
        assertThat(jsonMapper.readTree(approver1.get("/api/leave-requests").body())).hasSize(2);

        // Unknown request ID -> 404.
        assertThat(approver1.post("/api/leave-requests/999999/approve", "{}").statusCode()).isEqualTo(404);

        // Approve req1 -> 200 APPROVED, emits leave.approved with requestId & server-derived approver actor.
        HttpResponse<String> approveRes = approver1.post("/api/leave-requests/" + req1Id + "/approve", """
                {"note":"Coverage confirmed"}
                """);
        assertThat(approveRes.statusCode()).isEqualTo(200);
        JsonNode approved = jsonMapper.readTree(approveRes.body());
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("decidedByName").asString()).isEqualTo("Asha Approver");
        assertThat(approved.get("decisionNote").asString()).isEqualTo("Coverage confirmed");

        JsonNode approvedPayload = jsonMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT payload FROM producer_outbox WHERE event_id = ?",
                String.class,
                approved.get("decisionEventId").asString()
        ));
        assertThat(approvedPayload.get("type").asString()).isEqualTo("leave.approved");
        assertThat(approvedPayload.get("actor").asString()).isEqualTo("Asha Approver");
        assertThat(approvedPayload.get("data").get("requestId").asLong()).isEqualTo(req1Id);

        // Re-approving or rejecting an already APPROVED request -> 409 Conflict.
        assertThat(approver1.post("/api/leave-requests/" + req1Id + "/approve", "{}").statusCode()).isEqualTo(409);
        assertThat(approver1.post("/api/leave-requests/" + req1Id + "/reject", "{}").statusCode()).isEqualTo(409);

        // Reject req2 -> 200 REJECTED, emits leave.rejected.
        HttpResponse<String> rejectRes = approver1.post("/api/leave-requests/" + req2Id + "/reject", """
                {"note":"Team offsite"}
                """);
        assertThat(rejectRes.statusCode()).isEqualTo(200);
        JsonNode rejected = jsonMapper.readTree(rejectRes.body());
        assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
        JsonNode rejectedPayload = jsonMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT payload FROM producer_outbox WHERE event_id = ?",
                String.class,
                rejected.get("decisionEventId").asString()
        ));
        assertThat(rejectedPayload.get("type").asString()).isEqualTo("leave.rejected");
        assertThat(rejectedPayload.get("data").get("requestId").asLong()).isEqualTo(req2Id);

        // Self-approval ban: approver1 submits their own request and tries to approve/reject -> 403.
        HttpResponse<String> ownReqRes = approver1.post("/api/leave-requests", """
                {"employeeName":"Asha Approver","days":3,"leaveType":"Casual"}
                """);
        assertThat(ownReqRes.statusCode()).isEqualTo(201);
        long ownReqId = jsonMapper.readTree(ownReqRes.body()).get("id").asLong();
        assertThat(approver1.post("/api/leave-requests/" + ownReqId + "/approve", "{}").statusCode()).isEqualTo(403);
        assertThat(approver1.post("/api/leave-requests/" + ownReqId + "/reject", "{}").statusCode()).isEqualTo(403);

        // A DIFFERENT HR_ADMIN can approve approver1's request -> 200.
        SessionClient approver2 = new SessionClient();
        approver2.login("approver2@example.com", "ApproverPass123!");
        HttpResponse<String> peerApprove = approver2.post("/api/leave-requests/" + ownReqId + "/approve", "{}");
        assertThat(peerApprove.statusCode()).isEqualTo(200);
        assertThat(jsonMapper.readTree(peerApprove.body()).get("decidedByName").asString()).isEqualTo("Rohan Admin");
    }

    private void ensureUserWithRole(String email, String displayName, String rawPassword, boolean approver) {
        ProducerUser user = userRepository.findByEmail(email).orElseGet(() -> userRepository.saveAndFlush(
                new ProducerUser(
                        email,
                        displayName,
                        passwordEncoder.encode(rawPassword),
                        Instant.now().truncatedTo(ChronoUnit.MILLIS)
                )
        ));
        if (approver) {
            roleService.ensureApproverRole(user.getId());
        }
    }

    private class SessionClient {
        private final CookieManager cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient httpClient = HttpClient.newBuilder().cookieHandler(cookieManager).build();
        private String csrfToken;

        void ensureCsrf() throws Exception {
            if (csrfToken == null) {
                HttpResponse<String> res = get("/api/auth/csrf");
                assertThat(res.statusCode()).isEqualTo(200);
                csrfToken = jsonMapper.readTree(res.body()).get("token").asString();
            }
        }

        void register(String email, String displayName, String password) throws Exception {
            ensureCsrf();
            HttpResponse<String> res = post("/api/auth/register", """
                    {"email":"%s","displayName":"%s","password":"%s"}
                    """.formatted(email, displayName, password));
            assertThat(res.statusCode()).withFailMessage("register body=%s", res.body()).isEqualTo(201);
        }

        void login(String email, String password) throws Exception {
            ensureCsrf();
            HttpResponse<String> res = post("/api/auth/login", """
                    {"email":"%s","password":"%s"}
                    """.formatted(email, password));
            assertThat(res.statusCode()).withFailMessage("login body=%s", res.body()).isEqualTo(200);
        }

        HttpResponse<String> get(String path) throws Exception {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .GET()
                    .build();
            return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String body) throws Exception {
            ensureCsrf();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .header("X-XSRF-TOKEN", csrfToken)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        }
    }
}
