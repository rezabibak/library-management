
package com.library_management.integration.audit;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;

import com.library_management.fine.service.FineService;
import com.library_management.fine.service.OverdueFineService;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationService;
import com.library_management.reservation.service.ReservationExpirationService;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;

import org.springframework.security.core.authority
        .SimpleGrantedAuthority;

import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.transaction
        .IllegalTransactionStateException;

import org.springframework.transaction.support
        .TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class AuditIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private ReservationExpirationService expirationService;

    @Autowired
    private FineService fineService;

    @Autowired
    private OverdueFineService overdueFineService;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private Long bookId;

    @BeforeEach
    void setUp() {

        SecurityContextHolder.clearContext();

        // Clear shared test data before creating fixtures.
        jdbcTemplate.update(
                "DELETE FROM audit_logs"
        );

        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        reservationRepository.deleteAllInBatch();

        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();

        createUser("borrower", Role.USER);

        createUser("ali", Role.USER);

        createUser("reza", Role.USER);

        createUser("librarian", Role.LIBRARIAN);

        createUser("admin", Role.ADMIN);

        bookId = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        1
                )
        ).id();

        // Ignore fixture creation events in individual tests.
        jdbcTemplate.update(
                "DELETE FROM audit_logs"
        );
    }

    @AfterEach
    void clearSecurityContext() {

        // SecurityContextHolder uses thread-local storage.
        // Clearing it prevents authentication leaking
        // into subsequent tests.
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRecordBorrowAuditWithAuthenticatedActor() {

        authenticate("borrower", Role.USER);

        var loan = loanService.borrow(
                "borrower",
                bookId
        );

        Map<String, Object> audit =
                findAudit(
                        AuditAction.LOAN_CREATED,
                        AuditResourceType.LOAN,
                        loan.id()
                );

        assertEquals(
                "borrower",
                audit.get("actor")
        );

        assertEquals(
                "USER",
                audit.get("actor_type")
        );

        assertNotNull(
                audit.get("created_at")
        );

        assertEquals(
                bookId.toString(),
                audit.get("book_id")
        );
    }

    @Test
    void shouldRecordReservationCreation() {

        loanService.borrow(
                "borrower",
                bookId
        );

        authenticate("ali", Role.USER);

        var reservation = reservationService
                .createReservation(
                        "ali",
                        bookId
                );

        var audit = findAudit(
                AuditAction.RESERVATION_CREATED,
                AuditResourceType.RESERVATION,
                reservation.id()
        );

        assertEquals(
                "ali",
                audit.get("actor")
        );

        assertEquals(
                "USER",
                audit.get("actor_type")
        );

        assertEquals(
                bookId.toString(),
                audit.get("book_id")
        );
    }

    @Test
    void shouldRecordReturnAndAutomaticAllocation() {

        var loan = loanService.borrow(
                "borrower",
                bookId
        );

        var reservation = reservationService
                .createReservation(
                        "ali",
                        bookId
                );

        authenticate(
                "librarian",
                Role.LIBRARIAN
        );

        loanService.returnLoan(loan.id());

        var returnAudit = findAudit(
                AuditAction.LOAN_RETURNED,
                AuditResourceType.LOAN,
                loan.id()
        );

        var allocationAudit = findAudit(
                AuditAction.RESERVATION_ALLOCATED,
                AuditResourceType.RESERVATION,
                reservation.id()
        );

        // The return is performed by the librarian.
        assertEquals(
                "librarian",
                returnAudit.get("actor")
        );

        // Allocation is performed automatically.
        assertEquals(
                "SYSTEM",
                allocationAudit.get("actor")
        );

        assertEquals(
                "SYSTEM",
                allocationAudit.get("actor_type")
        );

        assertEquals(
                "librarian",
                allocationAudit.get("initiated_by")
        );
    }

    @Test
    void shouldRecordExpirationAsSystemOperation() {

        var loan = loanService.borrow(
                "borrower",
                bookId
        );

        var reservation = reservationService
                .createReservation(
                        "ali",
                        bookId
                );

        loanService.returnLoan(loan.id());

        makeReservationExpired(
                reservation.id()
        );

        // Simulate execution from a scheduled job
        // without an authenticated HTTP user.
        SecurityContextHolder.clearContext();

        assertTrue(
                expirationService.expireReservation(
                        reservation.id()
                )
        );

        var audit = findAudit(
                AuditAction.RESERVATION_EXPIRED,
                AuditResourceType.RESERVATION,
                reservation.id()
        );

        assertEquals(
                "SYSTEM",
                audit.get("actor")
        );

        assertEquals(
                "SYSTEM",
                audit.get("actor_type")
        );

        assertNull(
                audit.get("initiated_by")
        );
    }

    @Test
    void shouldRecordFineChangesOnlyOnce() {

        Long loanId = createOverdueLoan();

        assertTrue(
                overdueFineService
                        .recalculateFine(loanId)
        );

        assertFalse(
                overdueFineService
                        .recalculateFine(loanId)
        );

        // Reprocessing an unchanged fine must not
        // generate another audit entry.
        assertEquals(
                1L,
                countAudit(
                        AuditAction.FINE_UPDATED,
                        AuditResourceType.FINE,
                        loanId
                )
        );

        var audit = findAudit(
                AuditAction.FINE_UPDATED,
                AuditResourceType.FINE,
                loanId
        );

        assertEquals(
                "SYSTEM",
                audit.get("actor")
        );

        assertEquals(
                "SCHEDULED_RECALCULATION",
                audit.get("reason")
        );
    }

    @Test
    void shouldNotDuplicateAuditOnPaymentReplay() {

        Long loanId = createOverdueLoan();

        loanService.returnLoan(loanId);

        authenticate(
                "librarian",
                Role.LIBRARIAN
        );

        var first = idempotencyService.execute(
                "librarian",
                IdempotencyOperation.PAY_FINE,
                "audit-payment-key",
                Map.of("loanId", loanId),
                200,
                () -> fineService.payFine(loanId)
        );

        var second = idempotencyService.execute(
                "librarian",
                IdempotencyOperation.PAY_FINE,
                "audit-payment-key",
                Map.of("loanId", loanId),
                200,
                () -> fineService.payFine(loanId)
        );

        assertFalse(first.replayed());

        assertTrue(second.replayed());

        assertEquals(
                first.body(),
                second.body()
        );

        assertEquals(
                1L,
                countAudit(
                        AuditAction.FINE_PAID,
                        AuditResourceType.FINE,
                        loanId
                )
        );

        var audit = findAudit(
                AuditAction.FINE_PAID,
                AuditResourceType.FINE,
                loanId
        );

        assertEquals(
                "librarian",
                audit.get("actor")
        );
    }

    @Test
    void shouldRollbackAuditWithBusinessTransaction() {

        authenticate(
                "borrower",
                Role.USER
        );

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate
                        .executeWithoutResult(status -> {

                            var loan = loanService.borrow(
                                    "borrower",
                                    bookId
                            );

                            // The audit event is visible inside
                            // the current transaction.
                            assertEquals(
                                    1L,
                                    countAudit(
                                            AuditAction.LOAN_CREATED,
                                            AuditResourceType.LOAN,
                                            loan.id()
                                    )
                            );

                            // Force the business transaction
                            // to roll back after audit insertion.
                            throw new IllegalStateException(
                                    "Simulated transaction failure"
                            );
                        })
        );

        assertEquals(
                0L,
                loanRepository.count()
        );

        assertEquals(
                0L,
                totalAuditCount()
        );

        assertEquals(
                1,
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .getAvailableCopies()
        );
    }

    @Test
    void shouldRequireExistingTransaction() {

        // Audit events must not be committed independently
        // from their associated business operations.
        assertThrows(
                IllegalTransactionStateException.class,
                () -> auditService.record(
                        AuditAction.BOOK_UPDATED,
                        AuditResourceType.BOOK,
                        bookId,
                        Map.of(
                                "reason",
                                "invalid transaction"
                        )
                )
        );

        assertEquals(
                0L,
                totalAuditCount()
        );
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private void authenticate(
            String username,
            Role role) {

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        username,
                        null,
                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_" + role.name()
                                )
                        )
                );

        // Populate the security context for direct
        // service integration testing.
        var context =
                SecurityContextHolder
                        .createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    private void createUser(
            String username,
            Role role) {

        userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        "unused-test-password-hash",
                        role
                )
        );
    }

    private Long createOverdueLoan() {

        Long loanId = loanService.borrow(
                "borrower",
                bookId
        ).id();

        // Use a non-boundary overdue duration
        // to avoid flaky fine calculation tests.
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

        return loanId;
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

    private Map<String, Object> findAudit(
            AuditAction action,
            AuditResourceType resourceType,
            Long resourceId) {

        return jdbcTemplate.queryForMap(
                """
                        SELECT
                            actor,
                            actor_type,
                            created_at,
                            details ->> 'bookId'
                                AS book_id,
                            details ->> 'initiatedBy'
                                AS initiated_by,
                            details ->> 'reason'
                                AS reason
                        FROM audit_logs
                        WHERE action = ?
                          AND resource_type = ?
                          AND resource_id = ?
                        """,
                action.name(),
                resourceType.name(),
                resourceId
        );
    }

    private long countAudit(
            AuditAction action,
            AuditResourceType resourceType,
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
                        action.name(),
                        resourceType.name(),
                        resourceId
                )
        );
    }

    private long totalAuditCount() {

        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs",
                        Long.class
                )
        );
    }
}
