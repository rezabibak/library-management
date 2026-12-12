
package com.library_management.integration.job;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.job.MaintenanceJobService;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationService;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

import net.javacrumbs.shedlock.provider.jdbctemplate
        .JdbcTemplateLockProvider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@TestPropertySource(
        properties = "app.jobs.batch-size=2"
)
class ScheduledJobsIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private MaintenanceJobService maintenanceJobService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long bookId;

    @BeforeEach
    void setUp() {

        // Clear dependent records before their parent entities.
        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        reservationRepository.deleteAllInBatch();

        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();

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

    @Test
    void shouldProcessOverdueFines() {

        Long loanId = createOverdueLoan("ali");

        var result = maintenanceJobService
                .processOverdueFines();

        assertEquals(1L, result.processed());

        assertEquals(1L, result.updated());

        assertEquals(0L, result.failed());

        var loan = loanRepository
                .findById(loanId)
                .orElseThrow();

        assertEquals(
                0,
                new BigDecimal("10.00")
                        .compareTo(loan.getFineAmount())
        );
    }

    @Test
    void shouldNotDuplicateFinesOnRepeatedExecution() {

        Long loanId = createOverdueLoan("ali");

        var first = maintenanceJobService
                .processOverdueFines();

        BigDecimal originalAmount = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFineAmount();

        var second = maintenanceJobService
                .processOverdueFines();

        // A repeated job run must not charge
        // the same overdue period again.
        assertEquals(1L, first.updated());

        assertEquals(1L, second.processed());

        assertEquals(0L, second.updated());

        assertEquals(1L, second.skipped());

        assertEquals(0L, second.failed());

        BigDecimal currentAmount = loanRepository
                .findById(loanId)
                .orElseThrow()
                .getFineAmount();

        assertEquals(
                0,
                originalAmount.compareTo(currentAmount)
        );
    }

    @Test
    void shouldProcessOverdueLoansAcrossMultipleBatches() {

        // Batch size is two, so five loans require
        // three batches: 2 + 2 + 1.
        for (int i = 0; i < 5; i++) {

            createOverdueLoan(
                    "borrower-" + i
            );
        }

        var result = maintenanceJobService
                .processOverdueFines();

        assertEquals(5L, result.processed());

        assertEquals(5L, result.updated());

        assertEquals(0L, result.failed());

        assertEquals(
                5L,
                loanRepository.findAll()
                        .stream()
                        .filter(loan ->
                                loan.getFineAmount()
                                        .signum() > 0
                        )
                        .count()
        );
    }

    @Test
    void shouldExpireReservationAndAllocateNextUser() {

        Long singleCopyBookId =
                bookService.createBook(
                        new CreateBookRequest(
                                "Effective Java",
                                "Joshua Bloch",
                                "Programming",
                                "9780134685991",
                                1
                        )
                ).id();

        createUser("borrower");

        createUser("ali");

        createUser("reza");

        Long loanId = loanService.borrow(
                "borrower",
                singleCopyBookId
        ).id();

        var first = reservationService
                .createReservation(
                        "ali",
                        singleCopyBookId
                );

        var second = reservationService
                .createReservation(
                        "reza",
                        singleCopyBookId
                );

        loanService.returnLoan(loanId);

        // Simulate expiration without waiting 24 hours.
        makeReservationExpired(first.id());

        var result = maintenanceJobService
                .processExpiredReservations();

        assertEquals(1L, result.processed());

        assertEquals(1L, result.updated());

        assertEquals(0L, result.failed());

        assertEquals(
                ReservationStatus.EXPIRED,
                reservationRepository
                        .findById(first.id())
                        .orElseThrow()
                        .getStatus()
        );

        assertEquals(
                ReservationStatus.ALLOCATED,
                reservationRepository
                        .findById(second.id())
                        .orElseThrow()
                        .getStatus()
        );

        // The returned copy is still reserved,
        // not available to general borrowers.
        assertEquals(
                0,
                bookRepository
                        .findById(singleCopyBookId)
                        .orElseThrow()
                        .getAvailableCopies()
        );
    }

    @Test
    void shouldPreventConcurrentDistributedLockAcquisition()
            throws Exception {

        // Create two independent providers that share
        // the same PostgreSQL lock table.
        LockProvider firstProvider =
                createLockProvider("instance-a");

        LockProvider secondProvider =
                createLockProvider("instance-b");

        String lockName =
                "test-" + UUID.randomUUID();

        ExecutorService executor =
                Executors.newSingleThreadExecutor();

        SimpleLock firstLock = firstProvider
                .lock(lockConfiguration(lockName))
                .orElseThrow();

        try {

            // Attempt to acquire the same lock while
            // the first provider is still holding it.
            var future = executor.submit(() -> {

                var secondLock = secondProvider.lock(
                        lockConfiguration(lockName)
                );

                if (secondLock.isPresent()) {

                    secondLock.get().unlock();

                    return true;
                }

                return false;
            });

            assertFalse(
                    future.get(
                            10,
                            TimeUnit.SECONDS
                    )
            );

        } finally {

            firstLock.unlock();

            executor.shutdownNow();
        }
    }

    @Test
    void shouldAllowLockAcquisitionAfterRelease() {

        LockProvider firstProvider =
                createLockProvider("instance-a");

        LockProvider secondProvider =
                createLockProvider("instance-b");

        String lockName =
                "test-" + UUID.randomUUID();

        SimpleLock firstLock = firstProvider
                .lock(lockConfiguration(lockName))
                .orElseThrow();

        firstLock.unlock();

        // The second provider can acquire the lock
        // once the first provider has released it.
        SimpleLock secondLock = secondProvider
                .lock(lockConfiguration(lockName))
                .orElseThrow();

        try {

            assertNotNull(secondLock);

        } finally {

            secondLock.unlock();
        }
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private Long createOverdueLoan(
            String username) {

        createUser(username);

        Long loanId = loanService.borrow(
                username,
                bookId
        ).id();

        // A 36-hour delay avoids rounding boundaries.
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

        return loanId;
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

    private void makeReservationExpired(
            Long reservationId) {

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

    private LockProvider createLockProvider(
            String instanceName) {

        return new JdbcTemplateLockProvider(

                JdbcTemplateLockProvider
                        .Configuration
                        .builder()

                        .withJdbcTemplate(jdbcTemplate)

                        .withLockedByValue(instanceName)

                        .usingDbTime()

                        .build()
        );
    }

    private LockConfiguration lockConfiguration(
            String name) {

        return new LockConfiguration(

                Instant.now(),

                name,

                Duration.ofMinutes(1),

                // Release immediately after completion
                // to keep the integration test deterministic.
                Duration.ZERO
        );
    }
}
