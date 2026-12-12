
package com.library_management.integration.loan;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

class LoanHttpIntegrationTest
        extends AbstractIntegrationTest {

    private static final String PASSWORD =
            "TestPassword123!";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReservationRepository reservationRepository;

    private String passwordHash;

    private String userToken;

    private String librarianToken;

    private String adminToken;

    @BeforeEach
    void setUp() {

        reservationRepository.deleteAllInBatch();

        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();

        passwordHash =
                passwordEncoder.encode(PASSWORD);

        createUser("borrower", Role.USER);

        createUser("librarian", Role.LIBRARIAN);

        createUser("admin", Role.ADMIN);

        userToken = login("borrower");

        librarianToken = login("librarian");

        adminToken = login("admin");
    }

    // Test 01: Concurrent borrowing over HTTP

    @Test
    void shouldAllowOnlyOneHttpBorrowForLastCopy()
            throws Exception {

        Long bookId = createBook(
                "9780132350884",
                1
        );

        int requestCount = 10;

        List<String> tokens = new ArrayList<>();

        for (int i = 0; i < requestCount; i++) {

            String username = "concurrent-user-" + i;

            createUser(username, Role.USER);

            tokens.add(login(username));
        }

        // Warm Redis cache.
        assertEquals(
                1,
                getBook(bookId).availableCopies()
        );

        List<ResponseEntity<String>> responses =
                race(
                        requestCount,
                        index -> borrow(
                                tokens.get(index),
                                bookId,
                                newKey()
                        )
                );

        long successful = responses.stream()
                .filter(response ->
                        response.getStatusCode().value()
                                == 201
                )
                .count();

        long conflicts = responses.stream()
                .filter(response ->
                        response.getStatusCode().value()
                                == 409
                )
                .count();

        assertEquals(1L, successful);

        assertEquals(9L, conflicts);

        assertEquals(1L, loanRepository.count());

        assertEquals(0, availableCopies(bookId));

        assertEquals(
                0,
                getBook(bookId).availableCopies()
        );
    }

    // Test 02: Concurrent idempotent HTTP requests

    @Test
    void shouldReplayConcurrentIdenticalHttpRequests()
            throws Exception {

        Long bookId = createBook(
                "9780132350884",
                5
        );

        String key = newKey();

        var responses = race(
                2,
                index -> borrow(
                        userToken,
                        bookId,
                        key
                )
        );

        var first = responses.get(0);

        var second = responses.get(1);

        assertEquals(
                HttpStatus.CREATED,
                first.getStatusCode()
        );

        assertEquals(
                HttpStatus.CREATED,
                second.getStatusCode()
        );

        assertEquals(
                first.getBody(),
                second.getBody()
        );

        String firstReplay = first.getHeaders()
                .getFirst("Idempotency-Replayed");

        String secondReplay = second.getHeaders()
                .getFirst("Idempotency-Replayed");

        assertTrue(
                ("true".equals(firstReplay)
                        && "false".equals(secondReplay))
                        ||
                        ("false".equals(firstReplay)
                                && "true".equals(secondReplay))
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(4, availableCopies(bookId));

        assertEquals(
                1L,
                idempotencyCount()
        );
    }

    // Test 03: Maximum active loan limit

    @Test
    void shouldRejectFourthActiveLoan() {

        Long book1 = createBook(
                "9780132350884", 5
        );

        Long book2 = createBook(
                "9780134685991", 5
        );

        Long book3 = createBook(
                "9780321349606", 5
        );

        Long book4 = createBook(
                "9780201633610", 5
        );

        assertEquals(
                HttpStatus.CREATED,
                borrow(userToken, book1, newKey())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.CREATED,
                borrow(userToken, book2, newKey())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.CREATED,
                borrow(userToken, book3, newKey())
                        .getStatusCode()
        );

        var response = borrow(
                userToken,
                book4,
                newKey()
        );

        assertProblem(
                response,
                422,
                "Maximum active loan limit reached"
        );

        assertEquals(3L, loanRepository.count());

        assertEquals(5, availableCopies(book4));
    }

    // Test 04: Overdue loan restriction

    @Test
    void shouldRejectUserWithOverdueLoan()
            throws Exception {

        Long firstBook = createBook(
                "9780132350884", 5
        );

        Long secondBook = createBook(
                "9780134685991", 5
        );

        LoanResponse firstLoan = successfulBorrow(
                firstBook
        );

        // Simulate an overdue loan.
        makeOverdue(firstLoan.id());

        var response = borrow(
                userToken,
                secondBook,
                newKey()
        );

        assertProblem(
                response,
                422,
                "User has overdue loans"
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(5, availableCopies(secondBook));
    }

    // Test 05: Unpaid fine restriction

    @Test
    void shouldRejectUserWithUnpaidFine()
            throws Exception {

        Long firstBook = createBook(
                "9780132350884", 5
        );

        Long secondBook = createBook(
                "9780134685991", 5
        );

        LoanResponse firstLoan = successfulBorrow(
                firstBook
        );

        makeOverdue(firstLoan.id());

        // Returning an overdue book generates a fine.
        var returned = returnLoan(
                librarianToken,
                firstLoan.id()
        );

        assertEquals(
                HttpStatus.OK,
                returned.getStatusCode()
        );

        LoanResponse returnedLoan =
                objectMapper.readValue(
                        returned.getBody(),
                        LoanResponse.class
                );

        assertEquals(
                LoanStatus.RETURNED,
                returnedLoan.status()
        );

        assertTrue(
                returnedLoan.fineAmount().signum() > 0
        );

        assertFalse(returnedLoan.finePaid());

        var response = borrow(
                userToken,
                secondBook,
                newKey()
        );

        assertProblem(
                response,
                422,
                "User has unpaid fines"
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(5, availableCopies(secondBook));
    }

    // Test 06: Prevent deletion of borrowed book

    @Test
    void shouldRejectDeletingBookWithActiveLoan()
            throws Exception {

        Long bookId = createBook(
                "9780132350884", 5
        );

        successfulBorrow(bookId);

        var response = restTemplate.exchange(
                "/api/v1/admin/books/" + bookId,
                HttpMethod.DELETE,
                authenticatedRequest(adminToken),
                String.class
        );

        assertProblem(
                response,
                409,
                "Book has active loans"
        );

        assertFalse(
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .isDeleted()
        );

        assertEquals(4, availableCopies(bookId));
    }

    // Test 07: Normal user cannot return a loan

    @Test
    void shouldRejectReturnByNormalUser()
            throws Exception {

        Long bookId = createBook(
                "9780132350884", 5
        );

        LoanResponse loan = successfulBorrow(bookId);

        var response = returnLoan(
                userToken,
                loan.id()
        );

        assertEquals(
                HttpStatus.FORBIDDEN,
                response.getStatusCode()
        );

        assertEquals(
                LoanStatus.ACTIVE,
                loanRepository.findById(loan.id())
                        .orElseThrow()
                        .getStatus()
        );

        assertEquals(4, availableCopies(bookId));
    }

    // Test 08: Librarian can return a loan

    @Test
    void shouldAllowLibrarianToReturnLoan()
            throws Exception {

        Long bookId = createBook(
                "9780132350884", 5
        );

        LoanResponse loan = successfulBorrow(bookId);

        var response = returnLoan(
                librarianToken,
                loan.id()
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        LoanResponse result =
                objectMapper.readValue(
                        response.getBody(),
                        LoanResponse.class
                );

        assertEquals(
                LoanStatus.RETURNED,
                result.status()
        );

        assertNotNull(result.returnedAt());

        assertEquals(5, availableCopies(bookId));

        assertEquals(
                LoanStatus.RETURNED,
                loanRepository.findById(loan.id())
                        .orElseThrow()
                        .getStatus()
        );
    }

    // Test 09: Cache consistency after borrow and return

    @Test
    void shouldInvalidateCacheAfterBorrowAndReturn()
            throws Exception {

        Long bookId = createBook(
                "9780132350884", 1
        );

        // Populate details and search caches.
        assertEquals(
                1,
                getBook(bookId).availableCopies()
        );

        assertEquals(
                1L,
                availableSearchCount()
        );

        LoanResponse loan = successfulBorrow(bookId);

        assertEquals(
                0,
                getBook(bookId).availableCopies()
        );

        assertEquals(
                0L,
                availableSearchCount()
        );

        var response = returnLoan(
                librarianToken,
                loan.id()
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertEquals(
                1,
                getBook(bookId).availableCopies()
        );

        assertEquals(
                1L,
                availableSearchCount()
        );
    }

    // Test 10: Database inventory constraint

    @Test
    void shouldRejectNegativeInventoryAtDatabaseLevel() {

        Long bookId = createBook(
                "9780132350884", 1
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        """
                        UPDATE books
                        SET available_copies = -1
                        WHERE id = ?
                        """,
                        bookId
                )
        );

        assertEquals(1, availableCopies(bookId));
    }

    // Test 11: Partial unique index constraint

    @Test
    void shouldRejectDuplicateActiveLoanAtDatabaseLevel()
            throws Exception {

        Long bookId = createBook(
                "9780132350884", 5
        );

        LoanResponse loan = successfulBorrow(bookId);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        """
                        INSERT INTO loans (
                            user_id,
                            book_id,
                            status,
                            borrowed_at,
                            due_at,
                            fine_amount
                        )
                        SELECT
                            user_id,
                            book_id,
                            'ACTIVE',
                            borrowed_at,
                            due_at,
                            0
                        FROM loans
                        WHERE id = ?
                        """,
                        loan.id()
                )
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(4, availableCopies(bookId));
    }

    // ========================================
    // Helper methods
    // ========================================

    private void createUser(
            String username,
            Role role) {

        userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        passwordHash,
                        role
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

    private String newKey() {

        return UUID.randomUUID().toString();
    }

    private ResponseEntity<String> borrow(
            String token,
            Long bookId,
            String key) {

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        headers.setContentType(
                MediaType.APPLICATION_JSON
        );

        headers.set("Idempotency-Key", key);

        return restTemplate.postForEntity(
                "/api/v1/loans",
                new HttpEntity<>(
                        new BorrowRequest(bookId),
                        headers
                ),
                String.class
        );
    }

    private LoanResponse successfulBorrow(
            Long bookId) throws Exception {

        var response = borrow(
                userToken,
                bookId,
                newKey()
        );

        assertEquals(
                HttpStatus.CREATED,
                response.getStatusCode(),
                response.getBody()
        );

        return objectMapper.readValue(
                response.getBody(),
                LoanResponse.class
        );
    }

    private ResponseEntity<String> returnLoan(
            String token,
            Long loanId) {

        return restTemplate.exchange(
                "/api/v1/librarian/loans/"
                        + loanId + "/return",
                HttpMethod.POST,
                authenticatedRequest(token),
                String.class
        );
    }

    private HttpEntity<Void> authenticatedRequest(
            String token) {

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        return new HttpEntity<>(headers);
    }

    private BookResponse getBook(Long bookId) {

        var response = restTemplate.exchange(
                "/api/v1/books/" + bookId,
                HttpMethod.GET,
                authenticatedRequest(userToken),
                BookResponse.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        return Objects.requireNonNull(
                response.getBody()
        );
    }

    private long availableSearchCount()
            throws Exception {

        var response = restTemplate.exchange(
                "/api/v1/books?available=true",
                HttpMethod.GET,
                authenticatedRequest(userToken),
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        return objectMapper.readTree(
                response.getBody()
        ).get("totalElements").asLong();
    }

    private void makeOverdue(Long loanId) {

        int updated = jdbcTemplate.update(
                """
                UPDATE loans
                SET borrowed_at =
                        CURRENT_TIMESTAMP - INTERVAL '16 days',
                    due_at =
                        CURRENT_TIMESTAMP - INTERVAL '2 days'
                WHERE id = ?
                """,
                loanId
        );

        assertEquals(1, updated);
    }

    private int availableCopies(Long bookId) {

        return bookRepository.findById(bookId)
                .orElseThrow()
                .getAvailableCopies();
    }

    private long idempotencyCount() {

        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM idempotency_records",
                        Long.class
                )
        );
    }

    private void assertProblem(
            ResponseEntity<String> response,
            int expectedStatus,
            String expectedDetail) {

        assertEquals(
                expectedStatus,
                response.getStatusCode().value(),
                response.getBody()
        );

        MediaType contentType =
                response.getHeaders().getContentType();

        assertNotNull(contentType);

        assertTrue(
                MediaType.APPLICATION_PROBLEM_JSON
                        .isCompatibleWith(contentType)
        );

        assertNotNull(response.getBody());

        assertTrue(
                response.getBody().contains(
                        expectedDetail
                )
        );
    }

    private List<ResponseEntity<String>> race(
            int requestCount,
            IntFunction<ResponseEntity<String>> operation)
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(
                        requestCount
                );

        CountDownLatch ready =
                new CountDownLatch(requestCount);

        CountDownLatch start =
                new CountDownLatch(1);

        List<Future<ResponseEntity<String>>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < requestCount; i++) {

                final int index = i;

                futures.add(
                        executor.submit(() -> {

                            ready.countDown();

                            start.await();

                            return operation.apply(index);
                        })
                );
            }

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            List<ResponseEntity<String>> responses =
                    new ArrayList<>();

            for (var future : futures) {

                responses.add(
                        future.get(
                                30,
                                TimeUnit.SECONDS
                        )
                );
            }

            return responses;

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }
}
