
package com.library_management.integration.fine;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyResult;
import com.library_management.common.idempotency.IdempotencyService;

import com.library_management.fine.service.FineService;
import com.library_management.fine.service.OverdueFineService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.repository.ReservationRepository;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class FineIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private FineService fineService;

    @Autowired
    private OverdueFineService overdueFineService;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long userId;

    private Long loanId;

    private Long secondBookId;

    @BeforeEach
    void setUp() {

        // Remove dependent records before deleting
        // their parent entities.
        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        reservationRepository.deleteAllInBatch();
        loanRepository.deleteAllInBatch();
        refreshTokenRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
        bookRepository.deleteAllInBatch();

        User user = createUser(
                "borrower",
                Role.USER
        );

        userId = user.getId();

        createUser(
                "librarian",
                Role.LIBRARIAN
        );

        createUser(
                "another-user",
                Role.USER
        );

        Long firstBookId = createBook(
                "9780132350884"
        );

        secondBookId = createBook(
                "9780134685991"
        );

        // Create an active loan that can be made overdue.
        loanId = loanService.borrow(
                "borrower",
                firstBookId
        ).id();

        makeOverdue(loanId);
    }

    @Test
    void shouldCalculateOverdueFine() {

        assertTrue(
                overdueFineService.recalculateFine(
                        loanId
                )
        );

        var loan = loanRepository
                .findById(loanId)
                .orElseThrow();

        assertEquals(
                0,
                new BigDecimal("10.00")
                        .compareTo(loan.getFineAmount())
        );

        assertTrue(loan.hasUnpaidFine());
    }

    @Test
    void shouldNotIncreaseFineOnRepeatedCalculation() {

        assertTrue(
                overdueFineService.recalculateFine(
                        loanId
                )
        );

        BigDecimal originalAmount = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFineAmount();

        // Repeated execution within the same chargeable
        // period must not produce duplicate charges.
        assertFalse(
                overdueFineService.recalculateFine(
                        loanId
                )
        );

        BigDecimal updatedAmount = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFineAmount();

        assertEquals(
                0,
                originalAmount.compareTo(updatedAmount)
        );
    }

    @Test
    void shouldNotRecalculateFineForReturnedLoan() {

        var returned = loanService.returnLoan(loanId);

        assertFalse(
                overdueFineService.recalculateFine(
                        loanId
                )
        );

        var stored = loanRepository
                .findById(loanId)
                .orElseThrow();

        assertEquals(
                0,
                returned.fineAmount()
                        .compareTo(stored.getFineAmount())
        );
    }

    @Test
    void shouldSettleFineAndAllowBorrowingAgain() {

        loanService.returnLoan(loanId);

        // A user with an outstanding fine cannot borrow.
        assertThrows(
                BusinessRuleException.class,
                () -> loanService.borrow(
                        "borrower",
                        secondBookId
                )
        );

        var payment = fineService.payFine(loanId);

        assertTrue(payment.paid());

        assertNotNull(payment.paidAt());

        assertTrue(payment.amount().signum() > 0);

        // Settlement should remove the outstanding fine
        // restriction without deleting loan history.
        assertDoesNotThrow(
                () -> loanService.borrow(
                        "borrower",
                        secondBookId
                )
        );
    }

    @Test
    void shouldReturnOnlyCurrentUsersUnpaidFines() {

        loanService.returnLoan(loanId);

        var ownerFines = fineService.getMyUnpaidFines(
                "borrower",
                PageRequest.of(0, 20)
        );

        var otherFines = fineService.getMyUnpaidFines(
                "another-user",
                PageRequest.of(0, 20)
        );

        assertEquals(
                1L,
                ownerFines.totalElements()
        );

        assertEquals(
                userId,
                ownerFines.content()
                        .getFirst()
                        .userId()
        );

        assertEquals(
                0L,
                otherFines.totalElements()
        );
    }

    @Test
    void shouldExcludePaidFinesFromOutstandingList() {

        loanService.returnLoan(loanId);

        assertEquals(
                1L,
                fineService.getUserUnpaidFines(
                        userId,
                        PageRequest.of(0, 20)
                ).totalElements()
        );

        fineService.payFine(loanId);

        assertEquals(
                0L,
                fineService.getUserUnpaidFines(
                        userId,
                        PageRequest.of(0, 20)
                ).totalElements()
        );
    }

    @Test
    void shouldRejectPaymentForActiveLoan() {

        overdueFineService.recalculateFine(loanId);

        assertThrows(
                ConflictException.class,
                () -> fineService.payFine(loanId)
        );

        assertNull(
                loanRepository
                        .findById(loanId)
                        .orElseThrow()
                        .getFinePaidAt()
        );
    }

    @Test
    void shouldReplayOriginalFinePaymentResponse() {

        loanService.returnLoan(loanId);

        var original = payWithKey(
                loanId,
                "payment-001"
        );

        var firstPaidAt = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFinePaidAt();

        var replay = payWithKey(
                loanId,
                "payment-001"
        );

        assertEquals(200, original.status());

        assertEquals(200, replay.status());

        assertFalse(original.replayed());

        assertTrue(replay.replayed());

        assertEquals(
                original.body(),
                replay.body()
        );

        assertEquals(
                firstPaidAt,
                loanRepository
                        .findById(loanId)
                        .orElseThrow()
                        .getFinePaidAt()
        );
    }

    @Test
    void shouldRejectSamePaymentKeyForDifferentLoan() {

        loanService.returnLoan(loanId);

        payWithKey(
                loanId,
                "payment-001"
        );

        // The loan ID is part of the request fingerprint,
        // even though the payment endpoint has no body.
        assertThrows(
                ConflictException.class,
                () -> payWithKey(
                        loanId + 999,
                        "payment-001"
                )
        );
    }

    @Test
    void shouldPreventConcurrentDuplicatePayment()
            throws Exception {

        loanService.returnLoan(loanId);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready =
                new CountDownLatch(2);

        CountDownLatch start =
                new CountDownLatch(1);

        try {

            Callable<Integer> task = () -> {

                ready.countDown();

                start.await();

                try {

                    // Different keys simulate two independent
                    // payment attempts, not a request replay.
                    payWithKey(
                            loanId,
                            java.util.UUID.randomUUID()
                                    .toString()
                    );

                    return 200;

                } catch (ConflictException exception) {

                    return 409;
                }
            };

            var first = executor.submit(task);

            var second = executor.submit(task);

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            List<Integer> statuses = List.of(
                    first.get(
                            30,
                            TimeUnit.SECONDS
                    ),
                    second.get(
                            30,
                            TimeUnit.SECONDS
                    )
            );

            assertEquals(
                    1L,
                    statuses.stream()
                            .filter(s -> s == 200)
                            .count()
            );

            assertEquals(
                    1L,
                    statuses.stream()
                            .filter(s -> s == 409)
                            .count()
            );

            assertNotNull(
                    loanRepository
                            .findById(loanId)
                            .orElseThrow()
                            .getFinePaidAt()
            );

            Long paymentRecords =
                    jdbcTemplate.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM idempotency_records
                            WHERE operation = 'PAY_FINE'
                            """,
                            Long.class
                    );

            assertEquals(1L, paymentRecords);

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    @Test
    void shouldRollbackFinePaymentWhenTransactionFails() {

        loanService.returnLoan(loanId);

        // Simulate a failure after settlement but before
        // the idempotency transaction has committed.
        assertThrows(
                IllegalStateException.class,
                () -> idempotencyService.execute(
                        "librarian",
                        IdempotencyOperation.PAY_FINE,
                        "rollback-payment",
                        Map.of("loanId", loanId),
                        200,
                        () -> {

                            fineService.payFine(loanId);

                            throw new IllegalStateException(
                                    "Simulated payment failure"
                            );
                        }
                )
        );

        var stored = loanRepository
                .findById(loanId)
                .orElseThrow();

        assertNull(stored.getFinePaidAt());

        assertTrue(stored.hasUnpaidFine());

        Long records = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM idempotency_records
                WHERE operation = 'PAY_FINE'
                """,
                Long.class
        );

        assertEquals(0L, records);

        // Retrying the failed payment should now succeed.
        var retry = payWithKey(
                loanId,
                "rollback-payment"
        );

        assertEquals(200, retry.status());

        assertFalse(retry.replayed());
    }

    @Test
    void shouldReplayConcurrentPaymentsWithSameKey()
            throws Exception {

        loanService.returnLoan(loanId);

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

                return payWithKey(
                        loanId,
                        "concurrent-payment"
                );
            };

            var firstFuture = executor.submit(task);

            var secondFuture = executor.submit(task);

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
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

            assertEquals(200, first.status());

            assertEquals(200, second.status());

            assertEquals(first.body(), second.body());

            assertNotEquals(
                    first.replayed(),
                    second.replayed()
            );

            Long records = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM idempotency_records
                    WHERE operation = 'PAY_FINE'
                    """,
                    Long.class
            );

            assertEquals(1L, records);

            assertNotNull(
                    loanRepository
                            .findById(loanId)
                            .orElseThrow()
                            .getFinePaidAt()
            );

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private User createUser(
            String username,
            Role role) {

        return userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        "unused-test-password-hash",
                        role
                )
        );
    }

    private Long createBook(String isbn) {

        return bookService.createBook(
                new CreateBookRequest(
                        "Test Book " + isbn,
                        "Test Author",
                        "Programming",
                        isbn,
                        5
                )
        ).id();
    }

    private void makeOverdue(Long loanId) {

        // Use a non-boundary overdue duration to avoid
        // flaky tests around exact 24-hour transitions.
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
                loanId
        );

        assertEquals(1, updated);
    }

    private IdempotencyResult payWithKey(
            Long loanId,
            String key) {

        return idempotencyService.execute(
                "librarian",
                IdempotencyOperation.PAY_FINE,
                key,
                Map.of("loanId", loanId),
                200,
                () -> fineService.payFine(loanId)
        );
    }
}
