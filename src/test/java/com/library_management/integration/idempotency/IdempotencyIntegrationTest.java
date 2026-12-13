
package com.library_management.integration.idempotency;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;
import com.library_management.catalog.cache.CatalogVersionService;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyResult;
import com.library_management.common.idempotency.IdempotencyService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.crypto.password.PasswordEncoder;

import org.springframework.http.*;

import java.util.Objects;
import java.util.stream.Stream;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class IdempotencyIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private CatalogVersionService catalogVersionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ReservationRepository reservationRepository;

    private Long bookId;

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

        createUser("borrower");

        bookId = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        5
                )
        ).id();
    }

    // Test 01
    @Test
    void shouldReplayOriginalResponse() {

        long originalVersion =
                catalogVersionService.currentVersion();

        IdempotencyResult first = borrow(
                "borrower",
                "key-001",
                bookId
        );

        IdempotencyResult second = borrow(
                "borrower",
                "key-001",
                bookId
        );

        assertEquals(201, first.status());

        assertEquals(first.status(), second.status());

        assertEquals(first.body(), second.body());

        assertFalse(first.replayed());

        assertTrue(second.replayed());

        assertEquals(1L, loanRepository.count());

        assertEquals(1L, idempotencyCount());

        assertEquals(4, availableCopies());

        assertEquals(
                originalVersion + 1,
                catalogVersionService.currentVersion()
        );
    }

    // Test 02
    @Test
    void shouldRejectSameKeyWithDifferentRequest() {

        borrow(
                "borrower",
                "key-001",
                bookId
        );

        assertThrows(
                ConflictException.class,
                () -> borrow(
                        "borrower",
                        "key-001",
                        bookId + 999
                )
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(1L, idempotencyCount());

        assertEquals(4, availableCopies());
    }

    // Test 03
    @Test
    void shouldIsolateKeysBetweenUsers() {

        createUser("second-user");

        var first = borrow(
                "borrower",
                "shared-key",
                bookId
        );

        var second = borrow(
                "second-user",
                "shared-key",
                bookId
        );

        assertFalse(first.replayed());

        assertFalse(second.replayed());

        assertNotEquals(
                first.body(),
                second.body()
        );

        assertEquals(2L, loanRepository.count());

        assertEquals(2L, idempotencyCount());

        assertEquals(3, availableCopies());
    }

    // Test 04
    @Test
    void shouldRejectInvalidKey() {

        AtomicInteger executions =
                new AtomicInteger();

        assertThrows(
                IllegalArgumentException.class,
                () -> idempotencyService.execute(
                        "borrower",
                        IdempotencyOperation.BORROW,
                        "invalid key",
                        new BorrowRequest(bookId),
                        201,
                        () -> executions.incrementAndGet()
                )
        );

        assertEquals(0, executions.get());

        assertEquals(0L, idempotencyCount());

        assertEquals(5, availableCopies());
    }

    // Test 05
    @Test
    void shouldRollbackEverythingWhenActionFails() {

        long originalVersion =
                catalogVersionService.currentVersion();

        assertThrows(
                IllegalStateException.class,
                () -> idempotencyService.execute(
                        "borrower",
                        IdempotencyOperation.BORROW,
                        "rollback-key",
                        new BorrowRequest(bookId),
                        201,
                        () -> {

                            loanService.borrow(
                                    "borrower",
                                    bookId
                            );

                            throw new IllegalStateException(
                                    "Simulated failure"
                            );
                        }
                )
        );

        assertEquals(0L, loanRepository.count());

        assertEquals(0L, idempotencyCount());

        assertEquals(5, availableCopies());

        assertEquals(
                originalVersion,
                catalogVersionService.currentVersion()
        );

        var retry = borrow(
                "borrower",
                "rollback-key",
                bookId
        );

        assertEquals(201, retry.status());

        assertFalse(retry.replayed());

        assertEquals(1L, loanRepository.count());

        assertEquals(4, availableCopies());
    }

    // Test 06
    @Test
    void shouldExecuteConcurrentIdenticalRequestsOnce()
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready =
                new CountDownLatch(2);

        CountDownLatch start =
                new CountDownLatch(1);

        try {

            Callable<IdempotencyResult> task = () -> {

                ready.countDown();

                start.await();

                return borrow(
                        "borrower",
                        "concurrent-key",
                        bookId
                );
            };

            Future<IdempotencyResult> firstFuture =
                    executor.submit(task);

            Future<IdempotencyResult> secondFuture =
                    executor.submit(task);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            start.countDown();

            var first = firstFuture.get(
                    30,
                    TimeUnit.SECONDS
            );

            var second = secondFuture.get(
                    30,
                    TimeUnit.SECONDS
            );

            assertEquals(201, first.status());

            assertEquals(201, second.status());

            assertEquals(
                    first.body(),
                    second.body()
            );

            assertNotEquals(
                    first.replayed(),
                    second.replayed()
            );

            assertEquals(1L, loanRepository.count());

            assertEquals(1L, idempotencyCount());

            assertEquals(4, availableCopies());

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    // Test 07
    @Test
    void shouldRollbackKeyWhenBusinessRuleFails() {

        borrow(
                "borrower",
                "first-key",
                bookId
        );

        assertThrows(
                ConflictException.class,
                () -> borrow(
                        "borrower",
                        "second-key",
                        bookId
                )
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(1L, idempotencyCount());

        assertEquals(4, availableCopies());
    }

    @Test
    void shouldReevaluateRejectedKeyAfterCirculationStateChanges() {
        borrow("borrower", "original-loan", bookId);
        assertThrows(ConflictException.class, () -> borrow("borrower", "retryable-key", bookId));
        assertEquals(1, idempotencyCount());

        loanService.returnLoan(loanRepository.findAll().getFirst().getId());
        var first = borrow("borrower", "retryable-key", bookId);
        var replay = borrow("borrower", "retryable-key", bookId);

        assertEquals(201, first.status());
        assertFalse(first.replayed());
        assertEquals(first.body(), replay.body());
        assertTrue(replay.replayed());
        assertEquals(2, idempotencyCount());
        assertEquals(2, loanRepository.count());
        assertEquals(4, availableCopies());
    }

    @Test
    void shouldAcceptOnlyOnePayloadWhenDifferentPayloadsRaceForSameKey() throws Exception {
        long otherId = bookService.createBook(
                new CreateBookRequest("Other book", "Other author", "Programming", "9780134685991", 1)).id();
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = executor.submit(() -> raceBorrow(start, bookId));
            Future<Integer> second = executor.submit(() -> raceBorrow(start, otherId));
            assertEquals(Stream.of(201, 409).toList(),
                    Stream.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)).sorted().toList());
        }
        assertEquals(1, idempotencyCount());
        assertEquals(1, loanRepository.count());
    }

    private int raceBorrow(CyclicBarrier start, long id) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            return borrow("borrower", "competing-payload", id).status();
        } catch (ConflictException exception) {
            assertTrue(exception.getMessage().contains("different request"));
            return 409;
        }
    }

    // Test 08
    @Test
    void shouldReturnOriginalResponseAfterLoanReturned() {

        var original = borrow(
                "borrower",
                "original-key",
                bookId
        );

        Long loanId = loanRepository.findAll()
                .getFirst()
                .getId();

        loanService.returnLoan(loanId);

        assertEquals(5, availableCopies());

        var replay = borrow(
                "borrower",
                "original-key",
                bookId
        );

        assertTrue(replay.replayed());

        assertEquals(
                original.body(),
                replay.body()
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(5, availableCopies());
    }

    // Test 09
    @Test
    void shouldReplayIdenticalHttpResponse() {

        String token = loginHttpUser();

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        headers.setContentType(
                MediaType.APPLICATION_JSON
        );

        headers.set(
                "Idempotency-Key",
                "http-replay-key"
        );

        HttpEntity<BorrowRequest> request =
                new HttpEntity<>(
                        new BorrowRequest(bookId),
                        headers
                );

        var first = restTemplate.postForEntity(
                "/api/v1/loans",
                request,
                String.class
        );

        var second = restTemplate.postForEntity(
                "/api/v1/loans",
                request,
                String.class
        );

        assertEquals(
                HttpStatus.CREATED,
                first.getStatusCode()
        );

        assertEquals(
                first.getStatusCode(),
                second.getStatusCode()
        );

        assertEquals(
                first.getBody(),
                second.getBody()
        );

        assertEquals(
                "false",
                first.getHeaders()
                        .getFirst("Idempotency-Replayed")
        );

        assertEquals(
                "true",
                second.getHeaders()
                        .getFirst("Idempotency-Replayed")
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(1L, idempotencyCount());

        assertEquals(4, availableCopies());
    }

    // Test 10
    @Test
    void shouldRejectMissingIdempotencyHeader() {

        String token = loginHttpUser();

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(token);

        headers.setContentType(
                MediaType.APPLICATION_JSON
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
                HttpStatus.BAD_REQUEST,
                response.getStatusCode()
        );

        assertEquals(0L, loanRepository.count());

        assertEquals(0L, idempotencyCount());

        assertNotNull(response.getBody());

        assertTrue(
                response.getBody()
                        .contains("Idempotency-Key")
        );
    }

    // Helper methods

    private IdempotencyResult borrow(
            String username,
            String key,
            Long bookId) {

        BorrowRequest request =
                new BorrowRequest(bookId);

        return idempotencyService.execute(
                username,
                IdempotencyOperation.BORROW,
                key,
                request,
                201,
                () -> loanService.borrow(
                        username,
                        bookId
                )
        );
    }

    private void createUser(String username) {

        userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        "unused-test-password-hash",
                        Role.USER
                )
        );
    }

    private long idempotencyCount() {

        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM idempotency_records",
                        Long.class
                )
        );
    }

    private int availableCopies() {

        return bookRepository.findById(bookId)
                .orElseThrow()
                .getAvailableCopies();
    }

    private String loginHttpUser() {

        String password = "TestPassword123!";

        userRepository.saveAndFlush(
                new User(
                        "http-user",
                        "http-user@example.com",
                        passwordEncoder.encode(password),
                        Role.USER
                )
        );

        var response = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new LoginRequest(
                        "http-user",
                        password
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
}
