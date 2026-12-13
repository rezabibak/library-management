
package com.library_management.integration.actuator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;

import com.library_management.common.metrics.MaintenanceMetrics;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.job.JobExecutionResult;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class ActuatorIntegrationTest
        extends AbstractIntegrationTest {

    private static final String PASSWORD =
            "TestPassword123!";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MaintenanceMetrics maintenanceMetrics;

    private String adminToken;

    private String userToken;

    @BeforeEach
    void setUp() {

        resetBusinessData();

        String passwordHash =
                passwordEncoder.encode(PASSWORD);

        userRepository.saveAndFlush(
                new User(
                        "admin",
                        "admin@example.com",
                        passwordHash,
                        Role.ADMIN
                )
        );

        userRepository.saveAndFlush(
                new User(
                        "borrower",
                        "borrower@example.com",
                        passwordHash,
                        Role.USER
                )
        );

        adminToken = login("admin");

        userToken = login("borrower");
    }

    @Test
    void shouldExposePublicHealthWithoutDetails()
            throws Exception {

        var response = get(
                "/actuator/health",
                null
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        JsonNode health = read(response);

        assertEquals(
                "UP",
                health.path("status").asText()
        );

        // Anonymous clients must not receive internal
        // database or infrastructure information.
        assertFalse(health.has("components"));

        assertFalse(health.has("details"));

        assertNotNull(
                response.getHeaders()
                        .getFirst("X-Correlation-ID")
        );
    }

    @Test
    void shouldExposeDatabaseAndRedisHealthToAdmin()
            throws Exception {

        var response = get(
                "/actuator/health",
                adminToken
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        JsonNode health = read(response);

        JsonNode components =
                health.path("components");

        // Verify real PostgreSQL and Redis connections
        // provided by the shared Testcontainers setup.
        assertEquals(
                "UP",
                components.path("db")
                        .path("status")
                        .asText()
        );

        assertEquals(
                "UP",
                components.path("redis")
                        .path("status")
                        .asText()
        );
    }

    @Test
    void shouldExposePublicLivenessProbe()
            throws Exception {

        var response = get(
                "/actuator/health/liveness",
                null
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertEquals(
                "UP",
                read(response)
                        .path("status")
                        .asText()
        );
    }

    @Test
    void shouldExposePublicReadinessProbe()
            throws Exception {

        var response = get(
                "/actuator/health/readiness",
                null
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertEquals(
                "UP",
                read(response)
                        .path("status")
                        .asText()
        );
    }

    @Test
    void shouldRejectUnauthenticatedMetricsAccess() {

        var response = get(
                "/actuator/metrics",
                null
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                response.getStatusCode()
        );
    }

    @Test
    void shouldRejectMetricsAccessByRegularUser() {

        var response = get(
                "/actuator/metrics",
                userToken
        );

        assertEquals(
                HttpStatus.FORBIDDEN,
                response.getStatusCode()
        );
    }

    @Test
    void shouldExposeMetricsToAdmin()
            throws Exception {

        var response = get(
                "/actuator/metrics",
                adminToken
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        JsonNode names =
                read(response).path("names");

        assertTrue(
                containsMetric(
                        names,
                        "jvm.memory.used"
                )
        );

        assertTrue(
                containsMetric(
                        names,
                        "http.server.requests"
                )
        );
    }

    @Test
    void shouldExposeCustomJobMetrics()
            throws Exception {

        // Scheduling is disabled during integration tests,
        // so record a controlled maintenance result.
        maintenanceMetrics.recordCompletion(
                "actuator-test-job",
                new JobExecutionResult(
                        5,
                        4,
                        1,
                        0
                ),
                Duration.ofMillis(100)
        );

        var response = get(
                "/actuator/metrics/library.jobs.executions"
                        + "?tag=job:actuator-test-job"
                        + "&tag=outcome:success",
                adminToken
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        JsonNode metric = read(response);

        assertEquals(
                "library.jobs.executions",
                metric.path("name").asText()
        );

        JsonNode measurements =
                metric.path("measurements");

        boolean counterFound = false;

        for (JsonNode measurement : measurements) {

            if ("COUNT".equals(
                    measurement.path("statistic").asText()
            )) {

                counterFound = true;

                assertTrue(
                        measurement.path("value")
                                .asDouble() >= 1.0
                );
            }
        }

        assertTrue(counterFound);
    }

    @Test
    void shouldNotExposeSensitiveEnvironmentEndpoint() {

        // Even administrators must not access endpoints
        // that are not explicitly exposed over HTTP.
        var response = get(
                "/actuator/env",
                adminToken
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                response.getStatusCode()
        );
    }

    @Test
    void shouldExposeApplicationInfoToAdmin()
            throws Exception {

        var response = get(
                "/actuator/info",
                adminToken
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertEquals(
                "Library Management",
                read(response)
                        .path("app")
                        .path("name")
                        .asText()
        );
    }

    // ==========================================
    // HTTP helpers
    // ==========================================

    private ResponseEntity<String> get(
            String path,
            String token) {

        HttpHeaders headers = new HttpHeaders();

        if (token != null) {

            headers.setBearerAuth(token);
        }

        return restTemplate.exchange(
                path,
                HttpMethod.GET,
                new HttpEntity<Void>(headers),
                String.class
        );
    }

    private JsonNode read(
            ResponseEntity<String> response)
            throws Exception {

        return objectMapper.readTree(
                Objects.requireNonNull(
                        response.getBody()
                )
        );
    }

    private String login(String username) {

        var response = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new LoginRequest(
                        username,
                        PASSWORD
                ),
                TokenResponse.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        return Objects.requireNonNull(
                response.getBody()
        ).accessToken();
    }

    private boolean containsMetric(
            JsonNode names,
            String expectedName) {

        for (JsonNode name : names) {

            if (expectedName.equals(name.asText())) {

                return true;
            }
        }

        return false;
    }
}
