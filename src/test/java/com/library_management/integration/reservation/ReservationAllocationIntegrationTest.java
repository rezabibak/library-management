
package com.library_management.integration.reservation;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.dto.UpdateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.common.exception.ConflictException;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationService;
import com.library_management.reservation.service.ReservationExpirationService;

import com.library_management.user.entity.User;
import com.library_management.user.entity.Role;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;

import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class ReservationAllocationIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private ReservationExpirationService expirationService;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private LoanService loanService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long bookId;

    private Long originalLoanId;

    @BeforeEach
    void setUp() {

        // Delete child records before their parent records.
        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        reservationRepository.deleteAllInBatch();

        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();

        createUser("borrower");

        createUser("ali");

        createUser("reza");

        createUser("sara");

        bookId = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        1
                )
        ).id();

        // Make the only physical copy unavailable.
        originalLoanId = loanService
                .borrow("borrower", bookId)
                .id();
    }

    @Test
    void shouldAllocateReturnedCopyToFirstWaitingUser() {

        var first = reserve("ali");

        var second = reserve("reza");

        loanService.returnLoan(originalLoanId);

        var allocated = get("ali", first.id());

        var waiting = get("reza", second.id());

        assertEquals(
                ReservationStatus.ALLOCATED,
                allocated.status()
        );

        assertEquals(
                ReservationStatus.WAITING,
                waiting.status()
        );

        assertEquals(1L, waiting.queuePosition());

        assertEquals(
                Duration.ofHours(24),
                Duration.between(
                        allocated.allocatedAt(),
                        allocated.expiresAt()
                )
        );

        assertEquals(0, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldPreventOtherUsersFromTakingReservedCopy() {

        reserve("ali");

        loanService.returnLoan(originalLoanId);

        assertThrows(
                ConflictException.class,
                () -> loanService.borrow(
                        "sara",
                        bookId
                )
        );

        // The allocated copy belongs to Ali.
        assertEquals(0, availableCopies());

        assertEquals(
                1L,
                allocatedReservations()
        );

        assertInventoryInvariant();
    }

    @Test
    void shouldFulfillReservationWithoutDecreasingStockAgain() {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        assertEquals(0, availableCopies());

        var loan = loanService.borrow(
                "ali",
                bookId
        );

        assertEquals(
                LoanStatus.ACTIVE,
                loan.status()
        );

        assertEquals(
                ReservationStatus.FULFILLED,
                get("ali", reservation.id())
                        .status()
        );

        // The reserved copy was already deducted
        // during the allocation process.
        assertEquals(0, availableCopies());

        assertEquals(0L, allocatedReservations());

        assertInventoryInvariant();
    }

    @Test
    void shouldAllocateToNextUserAfterExpiration() {

        var first = reserve("ali");

        var second = reserve("reza");

        loanService.returnLoan(originalLoanId);

        makeExpired(first.id());

        assertTrue(
                expirationService.expireReservation(
                        first.id()
                )
        );

        assertEquals(
                ReservationStatus.EXPIRED,
                get("ali", first.id()).status()
        );

        var next = get("reza", second.id());

        assertEquals(
                ReservationStatus.ALLOCATED,
                next.status()
        );

        assertEquals(
                Duration.ofHours(24),
                Duration.between(
                        next.allocatedAt(),
                        next.expiresAt()
                )
        );

        assertEquals(0, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldReleaseExpiredCopyWhenQueueIsEmpty() {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        makeExpired(reservation.id());

        expirationService.expireReservation(
                reservation.id()
        );

        assertEquals(
                ReservationStatus.EXPIRED,
                get("ali", reservation.id())
                        .status()
        );

        assertEquals(1, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldTransferAllocatedCopyAfterCancellation() {

        var first = reserve("ali");

        var second = reserve("reza");

        loanService.returnLoan(originalLoanId);

        reservationService.cancelReservation(
                "ali",
                first.id()
        );

        assertEquals(
                ReservationStatus.CANCELLED,
                get("ali", first.id()).status()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                get("reza", second.id()).status()
        );

        assertEquals(0, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldReleaseCancelledCopyWhenQueueIsEmpty() {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        reservationService.cancelReservation(
                "ali",
                reservation.id()
        );

        assertEquals(
                ReservationStatus.CANCELLED,
                get("ali", reservation.id())
                        .status()
        );

        assertEquals(1, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldAllocateNewCopiesInFifoOrder() {

        var first = reserve("ali");

        var second = reserve("reza");

        var third = reserve("sara");

        // Two newly added copies should be allocated
        // to the first two waiting users.
        bookService.updateBook(
                bookId,
                new UpdateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        3
                )
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                get("ali", first.id()).status()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                get("reza", second.id()).status()
        );

        assertEquals(
                ReservationStatus.WAITING,
                get("sara", third.id()).status()
        );

        assertEquals(2L, allocatedReservations());

        assertEquals(0, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldNotProcessExpirationTwice() {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        makeExpired(reservation.id());

        assertTrue(
                expirationService.expireReservation(
                        reservation.id()
                )
        );

        assertFalse(
                expirationService.expireReservation(
                        reservation.id()
                )
        );

        // Repeated expiration must not create extra copies.
        assertEquals(1, availableCopies());

        assertInventoryInvariant();
    }

    @Test
    void shouldInvalidateCacheWhenAllocatedCopyIsReleased() {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        // Warm the cache with an unavailable book.
        assertEquals(
                0,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        makeExpired(reservation.id());

        expirationService.expireReservation(
                reservation.id()
        );

        assertEquals(
                1,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        assertInventoryInvariant();
    }

    @Test
    void shouldPreventDeletionWhileReservationIsAllocated() {

        reserve("ali");

        loanService.returnLoan(originalLoanId);

        assertThrows(
                ConflictException.class,
                () -> bookService.deleteBook(bookId)
        );

        assertFalse(
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .isDeleted()
        );

        assertInventoryInvariant();
    }

    @Test
    void shouldHandleConcurrentExpirationSafely()
            throws Exception {

        var reservation = reserve("ali");

        loanService.returnLoan(originalLoanId);

        makeExpired(reservation.id());

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready =
                new CountDownLatch(2);

        CountDownLatch start =
                new CountDownLatch(1);

        try {

            Callable<Boolean> task = () -> {

                ready.countDown();

                start.await();

                return expirationService
                        .expireReservation(
                                reservation.id()
                        );
            };

            Future<Boolean> first =
                    executor.submit(task);

            Future<Boolean> second =
                    executor.submit(task);

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            List<Boolean> results = List.of(
                    first.get(
                            30,
                            TimeUnit.SECONDS
                    ),
                    second.get(
                            30,
                            TimeUnit.SECONDS
                    )
            );

            // Only one worker should perform
            // the actual state transition.
            assertEquals(
                    1L,
                    results.stream()
                            .filter(Boolean::booleanValue)
                            .count()
            );

            assertEquals(1, availableCopies());

            assertInventoryInvariant();

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private ReservationResponse reserve(
            String username) {

        return reservationService.createReservation(
                username,
                bookId
        );
    }

    private ReservationResponse get(
            String username,
            Long reservationId) {

        return reservationService.getReservation(
                username,
                reservationId
        );
    }

    private void makeExpired(Long reservationId) {

        // Move all relevant timestamps together
        // to preserve database date constraints.
        int updated = jdbcTemplate.update(
                """
                        UPDATE reservations
                        SET created_at =
                                CURRENT_TIMESTAMP
                                - INTERVAL '26 hours',
                            allocated_at =
                                CURRENT_TIMESTAMP
                                - INTERVAL '25 hours',
                            expires_at =
                                CURRENT_TIMESTAMP
                                - INTERVAL '1 hour'
                        WHERE id = ?
                          AND status = 'ALLOCATED'
                        """,
                reservationId
        );

        assertEquals(1, updated);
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

    private int availableCopies() {

        return bookRepository
                .findById(bookId)
                .orElseThrow()
                .getAvailableCopies();
    }

    private long allocatedReservations() {

        return reservationRepository
                .countByBookIdAndStatus(
                        bookId,
                        ReservationStatus.ALLOCATED
                );
    }

    /**
     * Verify the main inventory invariant after
     * every important state transition.
     */
    private void assertInventoryInvariant() {

        var book = bookRepository
                .findById(bookId)
                .orElseThrow();

        Long activeLoans = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM loans
                        WHERE book_id = ?
                          AND status = 'ACTIVE'
                        """,
                Long.class,
                bookId
        );

        assertNotNull(activeLoans);

        long allocated = allocatedReservations();

        assertEquals(
                (long) book.getTotalCopies(),

                book.getAvailableCopies()
                        + activeLoans
                        + allocated
        );

        assertTrue(
                book.getAvailableCopies() >= 0
        );
    }
}
