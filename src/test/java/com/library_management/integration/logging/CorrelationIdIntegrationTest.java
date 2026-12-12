
package com.library_management.integration.logging;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.service.BookService;

import com.library_management.common.logging.CorrelationId;
import com.library_management.common.logging.JobCorrelationContext;

import com.library_management.fine.service.OverdueFineService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CorrelationIdIntegrationTest
        extends AbstractIntegrationTest {

    private static final String PASSWORD =
            "TestPassword123!";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private BookService bookService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private OverdueFineService overdueFineService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {

        // Reuse the shared test cleanup introduced
        // in the previous integration testing milestone.
        resetBusinessData();
    }

    @Test
    void shouldGenerateCorrelationIdForHttpRequest() {

        var response = restTemplate.getForEntity(
                "/actuator/health",
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        String correlationId = response
                .getHeaders()
                .getFirst(CorrelationId.HEADER_NAME);

        assertNotNull(correlationId);

        assertDoesNotThrow(
                () -> UUID.fromString(correlationId)
        );
    }

    @Test
    void shouldReturnClientProvidedCorrelationId() {

        HttpHeaders headers = new HttpHeaders();

        headers.set(
                CorrelationId.HEADER_NAME,
                "integration-trace-001"
        );

        var response = restTemplate.exchange(
                "/actuator/health",
                HttpMethod.GET,
                new HttpEntity<Void>(headers),
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertEquals(
                "integration-trace-001",
                response.getHeaders()
                        .getFirst(
                                CorrelationId.HEADER_NAME
                        )
        );
    }

    @Test
    void shouldIncludeCorrelationIdInUnauthorizedResponse() {

        HttpHeaders headers = new HttpHeaders();

        headers.set(
                CorrelationId.HEADER_NAME,
                "unauthorized-trace"
        );

        var response = restTemplate.exchange(
                "/api/v1/books",
                HttpMethod.GET,
                new HttpEntity<Void>(headers),
                String.class
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                response.getStatusCode()
        );

        // Authentication errors must retain the tracing
        // identifier assigned before Spring Security.
        assertEquals(
                "unauthorized-trace",
                response.getHeaders()
                        .getFirst(
                                CorrelationId.HEADER_NAME
                        )
        );
    }

    @Test
    void shouldIncludeCorrelationIdInForbiddenResponse() {

        String token = createUserAndLogin(
                "borrower"
        );

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        headers.set(
                CorrelationId.HEADER_NAME,
                "forbidden-trace"
        );

        var response = restTemplate.exchange(
                "/api/v1/admin/users",
                HttpMethod.GET,
                new HttpEntity<Void>(headers),
                String.class
        );

        assertEquals(
                HttpStatus.FORBIDDEN,
                response.getStatusCode()
        );

        assertEquals(
                "forbidden-trace",
                response.getHeaders()
                        .getFirst(
                                CorrelationId.HEADER_NAME
                        )
        );
    }

    @Test
    void shouldPersistRequestCorrelationIdInAuditLog()
            throws Exception {

        String token = createUserAndLogin(
                "borrower"
        );

        Long bookId = createBook();

        String correlationId =
                "borrow-audit-trace";

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        headers.setContentType(
                MediaType.APPLICATION_JSON
        );

        headers.set(
                "Idempotency-Key",
                UUID.randomUUID().toString()
        );

        headers.set(
                CorrelationId.HEADER_NAME,
                correlationId
        );

        var response = restTemplate.postForEntity(
                "/api/v1/loans",
                new HttpEntity<>(
                        new BorrowRequest(bookId),
                        headers
                ),
                String.class
        );

        assertEquals(
                HttpStatus.CREATED,
                response.getStatusCode(),
                response.getBody()
        );

        LoanResponse loan =
                objectMapper.readValue(
                        response.getBody(),
                        LoanResponse.class
                );

        String storedCorrelationId =
                jdbcTemplate.queryForObject(
                        """
                        SELECT correlation_id
                        FROM audit_logs
                        WHERE action = 'LOAN_CREATED'
                          AND resource_type = 'LOAN'
                          AND resource_id = ?
                        """,
                        String.class,
                        loan.id()
                );

        // The response and the persisted audit record
        // must contain the same request identifier.
        assertEquals(
                correlationId,
                response.getHeaders()
                        .getFirst(
                                CorrelationId.HEADER_NAME
                        )
        );

        assertEquals(
                correlationId,
                storedCorrelationId
        );
    }

    @Test
    void shouldPersistJobCorrelationIdInAuditLog() {

        createUserAndLogin("borrower");

        Long bookId = createBook();

        Long loanId = loanService.borrow(
                "borrower",
                bookId
        ).id();

        // Simulate an overdue loan without waiting.
        jdbcTemplate.update(
                """
                UPDATE loans
                SET borrowed_at =
                        CURRENT_TIMESTAMP
                        - INTERVAL '14 days 36 hours',

                    due_at =
                        CURRENT_TIMESTAMP
                        - INTERVAL '36 hours'

                WHERE id = ?
                """,
                loanId
        );

        JobCorrelationContext.run(
                "overdue-fine-job",
                () -> assertTrue(
                        overdueFineService
                                .recalculateFine(loanId)
                )
        );

        String storedCorrelationId =
                jdbcTemplate.queryForObject(
                        """
                        SELECT correlation_id
                        FROM audit_logs
                        WHERE action = 'FINE_UPDATED'
                          AND resource_type = 'FINE'
                          AND resource_id = ?
                        """,
                        String.class,
                        loanId
                );

        assertNotNull(storedCorrelationId);

        assertTrue(
                storedCorrelationId.startsWith(
                        "overdue-fine-job-"
                )
        );
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private String createUserAndLogin(
            String username) {

        userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        passwordEncoder.encode(PASSWORD),
                        Role.USER
                )
        );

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

    private Long createBook() {

        return bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        5
                )
        ).id();
    }
}
