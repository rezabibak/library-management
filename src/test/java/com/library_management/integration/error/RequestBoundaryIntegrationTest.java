package com.library_management.integration.error;

import com.fasterxml.jackson.databind.JsonNode;
import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.integration.AbstractIntegrationTest;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

class RequestBoundaryIntegrationTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "BoundaryFixture1!";
    private static final String TRACE_ID = "request-boundary-test";

    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private TestRestTemplate http;

    private User member;

    @BeforeEach
    void setUp() {
        resetBusinessData();
        String hash = encoder.encode(PASSWORD);
        member = users.save(new User("member", "member@example.com", hash, Role.USER));
        users.save(new User("admin", "admin@example.com", hash, Role.ADMIN));
        users.save(new User("librarian", "librarian@example.com", hash, Role.LIBRARIAN));
    }

    @ParameterizedTest
    @CsvSource({
            "/api/v1/books, member",
            "/api/v1/admin/users, admin",
            "/api/v1/loans/me, member",
            "/api/v1/reservations/me, member",
            "/api/v1/fines/me, member",
            "/api/v1/librarian/fines/users/{memberId}, librarian"
    })
    void rejectsPageOffsetsOutsideJpaIntegerRange(String path, String username) {
        path = path.replace("{memberId}", member.getId().toString());
        assertBadRequest(request(HttpMethod.GET, path + "?page=2147483647&size=100", username, null), path);
    }

    @ParameterizedTest
    @CsvSource({
            "/api/v1/books, member, invalidProperty",
            "/api/v1/admin/users, admin, invalidProperty",
            "/api/v1/admin/users, admin, passwordHash"
    })
    void rejectsUnknownOrSensitiveSortFields(String path, String username, String property) {
        assertBadRequest(request(HttpMethod.GET, path + "?sort=" + property, username, null), path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1.5"})
    void rejectsNumericRoleInsteadOfCreatingUser(String role) {
        String path = "/api/v1/admin/users";
        String body = """
                {"username":"unexpected","email":"unexpected@example.com","password":"BoundaryFixture1!","role":%s}
                """.formatted(role);
        assertBadRequest(request(HttpMethod.POST, path, "admin", body), path);
        assertThat(users.existsByUsername("unexpected")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "9223372036854775808"})
    void rejectsInvalidBookIdBeforeLookup(String id) {
        String path = "/api/v1/loans";
        assertBadRequest(request(HttpMethod.POST, path, "member", "{\"bookId\":" + id + "}"), path);
    }

    private ResponseEntity<JsonNode> request(HttpMethod method, String path, String username, String body) {
        var login = http.postForEntity("/api/v1/auth/login", new LoginRequest(username, PASSWORD), TokenResponse.class);
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(login.getBody().accessToken());
        headers.set("X-Correlation-ID", TRACE_ID);
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Idempotency-Key", "boundary-test");
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private void assertBadRequest(ResponseEntity<JsonNode> response, String path) {
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo(TRACE_ID);
        assertThat(response.getBody().path("status").asInt()).isEqualTo(400);
        assertThat(response.getBody().path("instance").asText()).isEqualTo(path);
        assertThat(response.getBody().path("correlationId").asText()).isEqualTo(TRACE_ID);
    }
}
