
package com.library_management.integration.business;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;

import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.fine.dto.FineResponse;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LibrarianBorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.reservation.dto.CreateReservationRequest;
import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;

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

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class BusinessHttpIntegrationTest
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
    private BookRepository bookRepository;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long borrowerId;

    private String borrowerToken;

    private String aliToken;

    private String rezaToken;

    private String librarianToken;

    private String adminToken;

    private Long bookId;

    @BeforeEach
    void setUp() {

        // Start each test with isolated business data.
        resetBusinessData();

        String passwordHash =
                passwordEncoder.encode(PASSWORD);

        borrowerId = createUser(
                "borrower",
                Role.USER,
                passwordHash
        );

        createUser("ali", Role.USER, passwordHash);

        createUser("reza", Role.USER, passwordHash);

        createUser(
                "librarian",
                Role.LIBRARIAN,
                passwordHash
        );

        createUser(
                "admin",
                Role.ADMIN,
                passwordHash
        );

        // Use real authentication instead of mocking
        // the Spring Security context.
        borrowerToken = login("borrower");

        aliToken = login("ali");

        rezaToken = login("reza");

        librarianToken = login("librarian");

        adminToken = login("admin");

        bookId = createBook(
                "9780132350884",
                1
        );
    }

    // ==========================================
    // Reservation HTTP tests
    // ==========================================

    // Test 01
    @Test
    void shouldCompleteFullFifoReservationLifecycle()
            throws Exception {

        var originalLoan = successfulBorrow(
                borrowerToken,
                bookId
        );

        var first = successfulReservation(
                aliToken,
                bookId
        );

        var second = successfulReservation(
                rezaToken,
                bookId
        );

        assertEquals(1L, first.queuePosition());

        assertEquals(2L, second.queuePosition());

        assertEquals(
                ReservationStatus.WAITING,
                first.status()
        );

        // Returning the book must allocate the copy
        // to the first user in the waiting queue.
        assertEquals(
                HttpStatus.OK,
                returnLoan(originalLoan.id())
                        .getStatusCode()
        );

        var allocated = getReservation(
                aliToken,
                first.id()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                allocated.status()
        );

        assertEquals(
                Duration.ofHours(24),
                Duration.between(
                        allocated.allocatedAt(),
                        allocated.expiresAt()
                )
        );

        assertEquals(
                1L,
                getReservation(
                        rezaToken,
                        second.id()
                ).queuePosition()
        );

        assertEquals(
                0,
                getBook(bookId).availableCopies()
        );

        // Fulfilling a reservation must not deduct
        // the reserved copy from inventory again.
        var aliLoan = successfulBorrow(
                aliToken,
                bookId
        );

        assertEquals(
                ReservationStatus.FULFILLED,
                getReservation(
                        aliToken,
                        first.id()
                ).status()
        );

        assertInventoryInvariant(bookId);

        // The next return should allocate the copy
        // to the second user in the original queue.
        assertEquals(
                HttpStatus.OK,
                returnLoan(aliLoan.id())
                        .getStatusCode()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                getReservation(
                        rezaToken,
                        second.id()
                ).status()
        );

        assertInventoryInvariant(bookId);
    }

    // Test 02
    @Test
    void shouldHideOtherUsersReservation()
            throws Exception {

        successfulBorrow(
                borrowerToken,
                bookId
        );

        var reservation =
                successfulReservation(
                        aliToken,
                        bookId
                );

        var response = request(
                HttpMethod.GET,
                "/api/v1/reservations/"
                        + reservation.id(),
                rezaToken,
                null,
                null
        );

        // Return 404 rather than exposing another
        // user's reservation information.
        assertProblem(response, 404);

        assertEquals(
                ReservationStatus.WAITING,
                getReservation(
                        aliToken,
                        reservation.id()
                ).status()
        );
    }

    // Test 03
    @Test
    void shouldPreventCancellingOtherUsersReservation()
            throws Exception {

        successfulBorrow(
                borrowerToken,
                bookId
        );

        var reservation =
                successfulReservation(
                        aliToken,
                        bookId
                );

        var response = request(
                HttpMethod.DELETE,
                "/api/v1/reservations/"
                        + reservation.id(),
                rezaToken,
                null,
                null
        );

        assertProblem(response, 404);

        assertEquals(
                ReservationStatus.WAITING,
                getReservation(
                        aliToken,
                        reservation.id()
                ).status()
        );

        assertEquals(
                0L,
                countAudit(
                        "RESERVATION_CANCELLED",
                        "RESERVATION",
                        reservation.id()
                )
        );
    }

    // Test 04
    @Test
    void shouldRejectReservationByAdmin() {

        var response = request(
                HttpMethod.POST,
                "/api/v1/reservations",
                adminToken,
                new CreateReservationRequest(bookId),
                null
        );

        assertProblem(response, 403);

        assertEquals(
                0L,
                reservationRepository.count()
        );
    }

    // Test 05
    @Test
    void shouldRejectUnauthenticatedReservation() {

        var response = request(
                HttpMethod.POST,
                "/api/v1/reservations",
                null,
                new CreateReservationRequest(bookId),
                null
        );

        assertProblem(response, 401);

        assertEquals(
                0L,
                reservationRepository.count()
        );
    }

    // Test 06
    @Test
    void shouldGiveReservedCopyOnlyToItsOwner()
            throws Exception {

        var originalLoan = successfulBorrow(
                borrowerToken,
                bookId
        );

        var reservation =
                successfulReservation(
                        aliToken,
                        bookId
                );

        assertEquals(
                HttpStatus.OK,
                returnLoan(originalLoan.id())
                        .getStatusCode()
        );

        // Both users try to borrow the same book,
        // but only Ali owns the allocated reservation.
        var responses = race(
                () -> borrow(
                        aliToken,
                        bookId,
                        newKey()
                ),
                () -> borrow(
                        rezaToken,
                        bookId,
                        newKey()
                )
        );

        assertEquals(
                HttpStatus.CREATED,
                responses.get(0).getStatusCode()
        );

        assertProblem(responses.get(1), 409);

        assertEquals(
                ReservationStatus.FULFILLED,
                getReservation(
                        aliToken,
                        reservation.id()
                ).status()
        );

        assertEquals(
                1L,
                activeLoans(bookId)
        );

        assertInventoryInvariant(bookId);
    }

    // Test 07
    @Test
    void shouldReplayConcurrentReservationFulfillment()
            throws Exception {

        var originalLoan = successfulBorrow(
                borrowerToken,
                bookId
        );

        var reservation =
                successfulReservation(
                        aliToken,
                        bookId
                );

        assertEquals(
                HttpStatus.OK,
                returnLoan(originalLoan.id())
                        .getStatusCode()
        );

        String key = newKey();

        // Two identical HTTP requests must produce
        // a single loan and a single fulfillment event.
        var responses = race(
                () -> borrow(aliToken, bookId, key),
                () -> borrow(aliToken, bookId, key)
        );

        assertReplay(
                responses.get(0),
                responses.get(1),
                HttpStatus.CREATED
        );

        assertEquals(
                1L,
                activeLoans(bookId)
        );

        assertEquals(
                ReservationStatus.FULFILLED,
                getReservation(
                        aliToken,
                        reservation.id()
                ).status()
        );

        assertEquals(
                1L,
                countAudit(
                        "RESERVATION_FULFILLED",
                        "RESERVATION",
                        reservation.id()
                )
        );

        LoanResponse loan = read(
                responses.getFirst(),
                LoanResponse.class
        );

        assertEquals(
                1L,
                countAudit(
                        "LOAN_CREATED",
                        "LOAN",
                        loan.id()
                )
        );

        assertInventoryInvariant(bookId);
    }

    // ==========================================
    // Fine HTTP tests
    // ==========================================

    // Test 08
    @Test
    void shouldExposeOnlyAuthenticatedUsersFines()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        var borrowerResponse = request(
                HttpMethod.GET,
                "/api/v1/fines/me",
                borrowerToken,
                null,
                null
        );

        var otherResponse = request(
                HttpMethod.GET,
                "/api/v1/fines/me",
                aliToken,
                null,
                null
        );

        assertEquals(
                HttpStatus.OK,
                borrowerResponse.getStatusCode()
        );

        assertEquals(
                HttpStatus.OK,
                otherResponse.getStatusCode()
        );

        var borrowerPage = objectMapper.readTree(
                borrowerResponse.getBody()
        );

        var otherPage = objectMapper.readTree(
                otherResponse.getBody()
        );

        assertEquals(
                1L,
                borrowerPage.get("totalElements")
                        .asLong()
        );

        assertEquals(
                loanId.longValue(),
                borrowerPage.get("content")
                        .get(0)
                        .get("loanId")
                        .asLong()
        );

        assertEquals(
                0L,
                otherPage.get("totalElements")
                        .asLong()
        );
    }

    // Test 09
    @Test
    void shouldRejectFinePaymentByRegularUser()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        var response = payFine(
                borrowerToken,
                loanId,
                newKey()
        );

        assertProblem(response, 403);

        assertNull(
                loanRepository.findById(loanId)
                        .orElseThrow()
                        .getFinePaidAt()
        );

        assertEquals(
                0L,
                countAudit(
                        "FINE_PAID",
                        "FINE",
                        loanId
                )
        );
    }

    // Test 10
    @Test
    void shouldRequireIdempotencyKeyForPayment()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        var response = payFine(
                librarianToken,
                loanId,
                null
        );

        assertProblem(response, 400);

        assertTrue(
                response.getBody()
                        .contains("Idempotency-Key")
        );

        assertNull(
                loanRepository.findById(loanId)
                        .orElseThrow()
                        .getFinePaidAt()
        );
    }

    // Test 11
    @Test
    void shouldReplayPaymentWithoutDuplicatingAudit()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        String key = newKey();

        var first = payFine(
                librarianToken,
                loanId,
                key
        );

        var second = payFine(
                librarianToken,
                loanId,
                key
        );

        assertReplay(
                first,
                second,
                HttpStatus.OK
        );

        FineResponse payment = read(
                first,
                FineResponse.class
        );

        assertTrue(payment.paid());

        assertNotNull(payment.paidAt());

        assertEquals(
                0,
                new BigDecimal("10.00")
                        .compareTo(payment.amount())
        );

        assertEquals(
                1L,
                countAudit(
                        "FINE_PAID",
                        "FINE",
                        loanId
                )
        );

        // Verify that the audit actor is the librarian,
        // not the member whose fine was settled.
        assertEquals(
                "librarian",
                findAuditActor(
                        "FINE_PAID",
                        "FINE",
                        loanId
                )
        );

        assertEquals(
                1L,
                Objects.requireNonNull(
                        jdbcTemplate.queryForObject(
                                """
                                SELECT COUNT(*)
                                FROM idempotency_records
                                WHERE operation = 'PAY_FINE'
                                """,
                                Long.class
                        )
                ).longValue()
        );
    }

    // Test 12
    @Test
    void shouldRejectDuplicatePaymentWithDifferentKey()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        var first = payFine(
                librarianToken,
                loanId,
                newKey()
        );

        assertEquals(
                HttpStatus.OK,
                first.getStatusCode()
        );

        var originalPaidAt = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFinePaidAt();

        var second = payFine(
                librarianToken,
                loanId,
                newKey()
        );

        assertProblem(second, 409);

        assertEquals(
                originalPaidAt,
                loanRepository.findById(loanId)
                        .orElseThrow()
                        .getFinePaidAt()
        );

        assertEquals(
                1L,
                countAudit(
                        "FINE_PAID",
                        "FINE",
                        loanId
                )
        );
    }

    // Test 13
    @Test
    void shouldAllowBorrowingAfterFineSettlement()
            throws Exception {

        Long loanId = createReturnedOverdueLoan();

        Long secondBookId = createBook(
                "9780134685991",
                1
        );

        var rejectedBorrow = borrow(
                borrowerToken,
                secondBookId,
                newKey()
        );

        assertProblem(rejectedBorrow, 422);

        assertTrue(
                rejectedBorrow.getBody()
                        .contains("User has unpaid fines")
        );

        assertEquals(
                HttpStatus.OK,
                payFine(
                        librarianToken,
                        loanId,
                        newKey()
                ).getStatusCode()
        );

        var successfulBorrow = borrow(
                borrowerToken,
                secondBookId,
                newKey()
        );

        assertEquals(
                HttpStatus.CREATED,
                successfulBorrow.getStatusCode()
        );

        assertEquals(
                1L,
                activeLoans(secondBookId)
        );

        assertInventoryInvariant(secondBookId);
    }

    // ==========================================
    // Cross-module business tests
    // ==========================================

    // Test 14
    @Test
    void shouldRecordActualLibrarianAsBorrowActor()
            throws Exception {

        var response = request(
                HttpMethod.POST,
                "/api/v1/librarian/loans",
                librarianToken,
                new LibrarianBorrowRequest(
                        borrowerId,
                        bookId
                ),
                newKey()
        );

        assertEquals(
                HttpStatus.CREATED,
                response.getStatusCode()
        );

        LoanResponse loan = read(
                response,
                LoanResponse.class
        );

        assertEquals(
                borrowerId,
                loan.userId()
        );

        assertEquals(
                "librarian",
                findAuditActor(
                        "LOAN_CREATED",
                        "LOAN",
                        loan.id()
                )
        );

        // Distinguish the actor performing the operation
        // from the actual owner of the loan.
        String auditedUserId =
                jdbcTemplate.queryForObject(
                        """
                        SELECT details ->> 'userId'
                        FROM audit_logs
                        WHERE action = 'LOAN_CREATED'
                          AND resource_type = 'LOAN'
                          AND resource_id = ?
                        """,
                        String.class,
                        loan.id()
                );

        assertEquals(
                borrowerId.toString(),
                auditedUserId
        );

        assertInventoryInvariant(bookId);
    }

    // Test 15
    @Test
    void shouldTransferAllocatedCopyAfterHttpCancellation()
            throws Exception {

        var loan = successfulBorrow(
                borrowerToken,
                bookId
        );

        var first = successfulReservation(
                aliToken,
                bookId
        );

        var second = successfulReservation(
                rezaToken,
                bookId
        );

        assertEquals(
                HttpStatus.OK,
                returnLoan(loan.id())
                        .getStatusCode()
        );

        // Populate the catalog cache before cancellation.
        assertEquals(
                0,
                getBook(bookId).availableCopies()
        );

        var cancelled = request(
                HttpMethod.DELETE,
                "/api/v1/reservations/" + first.id(),
                aliToken,
                null,
                null
        );

        assertEquals(
                HttpStatus.NO_CONTENT,
                cancelled.getStatusCode()
        );

        assertEquals(
                ReservationStatus.CANCELLED,
                getReservation(
                        aliToken,
                        first.id()
                ).status()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                getReservation(
                        rezaToken,
                        second.id()
                ).status()
        );

        assertEquals(
                "ali",
                findAuditActor(
                        "RESERVATION_CANCELLED",
                        "RESERVATION",
                        first.id()
                )
        );

        assertEquals(
                "SYSTEM",
                findAuditActor(
                        "RESERVATION_ALLOCATED",
                        "RESERVATION",
                        second.id()
                )
        );

        // The copy remains unavailable while it belongs
        // to the next reservation holder.
        assertEquals(
                0,
                getBook(bookId).availableCopies()
        );

        assertInventoryInvariant(bookId);
    }

    // ==========================================
    // HTTP helpers
    // ==========================================

    private ResponseEntity<String> request(
            HttpMethod method,
            String path,
            String token,
            Object body,
            String idempotencyKey) {

        HttpHeaders headers = new HttpHeaders();

        if (token != null) {

            headers.setBearerAuth(token);
        }

        if (body != null) {

            headers.setContentType(
                    MediaType.APPLICATION_JSON
            );
        }

        if (idempotencyKey != null) {

            headers.set(
                    "Idempotency-Key",
                    idempotencyKey
            );
        }

        return restTemplate.exchange(
                path,
                method,
                new HttpEntity<>(body, headers),
                String.class
        );
    }

    private ResponseEntity<String> borrow(
            String token,
            Long bookId,
            String key) {

        return request(
                HttpMethod.POST,
                "/api/v1/loans",
                token,
                new BorrowRequest(bookId),
                key
        );
    }

    private LoanResponse successfulBorrow(
            String token,
            Long bookId) throws Exception {

        var response = borrow(
                token,
                bookId,
                newKey()
        );

        assertEquals(
                HttpStatus.CREATED,
                response.getStatusCode(),
                response.getBody()
        );

        return read(
                response,
                LoanResponse.class
        );
    }

    private ReservationResponse successfulReservation(
            String token,
            Long bookId) throws Exception {

        var response = request(
                HttpMethod.POST,
                "/api/v1/reservations",
                token,
                new CreateReservationRequest(bookId),
                null
        );

        assertEquals(
                HttpStatus.CREATED,
                response.getStatusCode(),
                response.getBody()
        );

        return read(
                response,
                ReservationResponse.class
        );
    }

    private ReservationResponse getReservation(
            String token,
            Long reservationId) throws Exception {

        var response = request(
                HttpMethod.GET,
                "/api/v1/reservations/"
                        + reservationId,
                token,
                null,
                null
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode(),
                response.getBody()
        );

        return read(
                response,
                ReservationResponse.class
        );
    }

    private ResponseEntity<String> returnLoan(
            Long loanId) {

        return request(
                HttpMethod.POST,
                "/api/v1/librarian/loans/"
                        + loanId
                        + "/return",
                librarianToken,
                null,
                null
        );
    }

    private ResponseEntity<String> payFine(
            String token,
            Long loanId,
            String key) {

        return request(
                HttpMethod.POST,
                "/api/v1/librarian/fines/"
                        + loanId
                        + "/pay",
                token,
                null,
                key
        );
    }

    private BookResponse getBook(Long bookId)
            throws Exception {

        var response = request(
                HttpMethod.GET,
                "/api/v1/books/" + bookId,
                borrowerToken,
                null,
                null
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        return read(
                response,
                BookResponse.class
        );
    }

    private <T> T read(
            ResponseEntity<String> response,
            Class<T> type) throws Exception {

        return objectMapper.readValue(
                Objects.requireNonNull(
                        response.getBody()
                ),
                type
        );
    }

    // ==========================================
    // Fixture helpers
    // ==========================================

    private Long createUser(
            String username,
            Role role,
            String passwordHash) {

        return userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        passwordHash,
                        role
                )
        ).getId();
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

    private Long createBook(
            String isbn,
            int copies) {

        return bookService.createBook(
                new CreateBookRequest(
                        "Test Book " + isbn,
                        "Test Author",
                        "Programming",
                        isbn,
                        copies
                )
        ).id();
    }

    private Long createReturnedOverdueLoan()
            throws Exception {

        var loan = successfulBorrow(
                borrowerToken,
                bookId
        );

        // Avoid exact 24-hour boundaries to keep
        // fine calculation tests deterministic.
        int updated = jdbcTemplate.update(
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
                loan.id()
        );

        assertEquals(1, updated);

        var returned = returnLoan(loan.id());

        assertEquals(
                HttpStatus.OK,
                returned.getStatusCode()
        );

        return loan.id();
    }

    private String newKey() {

        return UUID.randomUUID().toString();
    }

    // ==========================================
    // Database assertion helpers
    // ==========================================

    private long activeLoans(Long bookId) {

        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM loans
                        WHERE book_id = ?
                          AND status = 'ACTIVE'
                        """,
                        Long.class,
                        bookId
                )
        );
    }

    private long countAudit(
            String action,
            String resourceType,
            Long resourceId) {

        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM audit_logs
                        WHERE action = ?
                          AND resource_type = ?
                          AND resource_id = ?
                        """,
                        Long.class,
                        action,
                        resourceType,
                        resourceId
                )
        );
    }

    private String findAuditActor(
            String action,
            String resourceType,
            Long resourceId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT actor
                FROM audit_logs
                WHERE action = ?
                  AND resource_type = ?
                  AND resource_id = ?
                """,
                String.class,
                action,
                resourceType,
                resourceId
        );
    }

    /**
     * Verify that all physical copies are accounted for
     * after borrowing, returning or reservation changes.
     */
    private void assertInventoryInvariant(Long bookId) {

        var book = bookRepository
                .findById(bookId)
                .orElseThrow();

        long allocated = reservationRepository
                .countByBookIdAndStatus(
                        bookId,
                        ReservationStatus.ALLOCATED
                );

        assertEquals(
                (long) book.getTotalCopies(),

                book.getAvailableCopies()
                        + activeLoans(bookId)
                        + allocated
        );

        assertTrue(
                book.getAvailableCopies() >= 0
        );
    }

    // ==========================================
    // HTTP assertion helpers
    // ==========================================

    private void assertProblem(
            ResponseEntity<String> response,
            int expectedStatus) {

        assertEquals(
                expectedStatus,
                response.getStatusCode().value(),
                response.getBody()
        );

        MediaType contentType =
                response.getHeaders()
                        .getContentType();

        assertNotNull(contentType);

        assertTrue(
                MediaType.APPLICATION_PROBLEM_JSON
                        .isCompatibleWith(contentType)
        );

        assertNotNull(response.getBody());

        // Verify that the HTTP status and the RFC 7807
        // response body describe the same error.
        try {

            var problem = objectMapper.readTree(
                    response.getBody()
            );

            assertEquals(
                    expectedStatus,
                    problem.get("status").asInt()
            );

        } catch (Exception exception) {

            fail(
                    "Invalid Problem Details response",
                    exception
            );
        }
    }

    private void assertReplay(
            ResponseEntity<String> first,
            ResponseEntity<String> second,
            HttpStatus expectedStatus) {

        assertEquals(
                expectedStatus,
                first.getStatusCode()
        );

        assertEquals(
                expectedStatus,
                second.getStatusCode()
        );

        assertEquals(
                first.getBody(),
                second.getBody()
        );

        String firstHeader = first.getHeaders()
                .getFirst("Idempotency-Replayed");

        String secondHeader = second.getHeaders()
                .getFirst("Idempotency-Replayed");

        // Exactly one response must be the original,
        // while the other response must be replayed.
        assertTrue(
                ("false".equals(firstHeader)
                        && "true".equals(secondHeader))
                        ||
                        ("true".equals(firstHeader)
                                && "false".equals(secondHeader))
        );
    }

    // ==========================================
    // Concurrency helper
    // ==========================================

    private List<ResponseEntity<String>> race(
            Callable<ResponseEntity<String>> firstTask,
            Callable<ResponseEntity<String>> secondTask)
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready =
                new CountDownLatch(2);

        CountDownLatch start =
                new CountDownLatch(1);

        try {

            Future<ResponseEntity<String>> first =
                    executor.submit(() -> {

                        ready.countDown();

                        start.await();

                        return firstTask.call();
                    });

            Future<ResponseEntity<String>> second =
                    executor.submit(() -> {

                        ready.countDown();

                        start.await();

                        return secondTask.call();
                    });

            // Release both workers only after they
            // have reached the starting barrier.
            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            return List.of(
                    first.get(
                            30,
                            TimeUnit.SECONDS
                    ),
                    second.get(
                            30,
                            TimeUnit.SECONDS
                    )
            );

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }
}
