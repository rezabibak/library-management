package com.library_management.loan.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.time.DatabaseClock;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.entity.Loan;
import com.library_management.loan.mapper.LoanMapper;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationAllocationService;
import com.library_management.user.entity.User;
import com.library_management.user.entity.Role;
import com.library_management.user.repository.UserRepository;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class LoanService {

    private final LoanRepository loanRepository;

    private final UserRepository userRepository;

    private final BookRepository bookRepository;

    private final LoanPolicy loanPolicy;

    private final CatalogVersionService catalogVersionService;

    private final FineCalculator fineCalculator;

    private final Duration loanDuration;

    private final ReservationRepository reservationRepository;

    private final ReservationAllocationService reservationAllocationService;

    private final DatabaseClock databaseClock;

    private final AuditService auditService;

    public LoanService(LoanRepository loanRepository, UserRepository userRepository, BookRepository bookRepository, LoanPolicy loanPolicy, CatalogVersionService catalogVersionService, FineCalculator fineCalculator, ReservationRepository reservationRepository, ReservationAllocationService reservationAllocationService, DatabaseClock databaseClock, AuditService auditService,

                       @Value("${app.loan.duration}") Duration loanDuration) {

        if (loanDuration.isZero() || loanDuration.isNegative()) {

            throw new IllegalArgumentException("Loan duration must be positive");
        }

        this.loanRepository = loanRepository;
        this.userRepository = userRepository;
        this.bookRepository = bookRepository;
        this.loanPolicy = loanPolicy;
        this.catalogVersionService = catalogVersionService;
        this.fineCalculator = fineCalculator;

        this.reservationRepository = reservationRepository;

        this.reservationAllocationService = reservationAllocationService;

        this.databaseClock = databaseClock;

        this.auditService = auditService;

        this.loanDuration = loanDuration;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse borrow(String username, Long bookId) {

        // 1. Lock user
        User user = userRepository.findByUsernameForUpdate(username).orElseThrow(() -> new ResourceNotFoundException("User not found"));

        return createLoan(user, bookId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse borrowForUser(Long userId, Long bookId) {

        // 1. Lock user
        User user = userRepository.findByIdForUpdate(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));

        return createLoan(user, bookId);
    }


    private LoanResponse createLoan(User user, Long bookId) {

        if (!user.isEnabled()) {

            throw new BusinessRuleException("User account is disabled");
        }

        if (user.getRole() != Role.USER) {

            throw new BusinessRuleException("Only regular users can borrow books");
        }

        // The user is already locked by the caller.
        // Acquire the book lock before changing inventory.
        Book book = findBookForUpdate(bookId);

        Instant now = databaseClock.now();

        // Reservation holders must satisfy the same business
        // rules as regular borrowers.
        loanPolicy.validateBorrowing(user.getId(), bookId, now);

        // Process expired allocations and give the waiting
        // queue priority before allowing a regular borrow.
        reservationAllocationService.rebalance(book, now);

        var allocatedReservation = reservationRepository.findByUserIdAndBookIdAndStatus(user.getId(), bookId, ReservationStatus.ALLOCATED);


        if (allocatedReservation.isPresent()) {

            var reservation = allocatedReservation.get();

            // Convert the reserved copy into an active loan
            // without decreasing available inventory again.
            reservation.fulfill(now);

            auditService.record(
                    AuditAction.RESERVATION_FULFILLED,
                    AuditResourceType.RESERVATION,
                    reservation.getId(),
                    Map.of(
                            "userId", user.getId(),
                            "bookId", bookId
                    )
            );

        } else {

            book.borrowCopy();
        }


        Loan loan = new Loan(user, book, now, now.plus(loanDuration));

        Loan savedLoan = loanRepository.saveAndFlush(loan);

        // Record the borrower separately from the actor because
        // a librarian may create the loan on behalf of a user.
        auditService.record(
                AuditAction.LOAN_CREATED,
                AuditResourceType.LOAN,
                savedLoan.getId(),
                Map.of(
                        "userId", user.getId(),
                        "bookId", bookId,
                        "dueAt", savedLoan.getDueAt(),
                        "fromReservation",
                        allocatedReservation.isPresent()
                )
        );


        // Keep the inventory update and cache version change
        // inside the same database transaction.
        catalogVersionService.increment();

        return LoanMapper.toResponse(savedLoan, now);
    }


    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse returnLoan(Long loanId) {

        // Read immutable foreign keys before acquiring locks.
        var reference = loanRepository.findReferenceById(loanId).orElseThrow(() -> loanNotFound(loanId));

        // Maintain the global lock order:
        // User -> Book -> Loan -> Reservation.
        userRepository.findByIdForUpdate(reference.getUserId()).orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Book book = findBookForUpdate(reference.getBookId());

        Loan loan = loanRepository.findByIdForUpdate(loanId).orElseThrow(() -> loanNotFound(loanId));

        if (!loan.isActive()) {

            throw new ConflictException("Loan is already returned");
        }

        Instant now = databaseClock.now();

        // Calculate the final fine even if the scheduled
        // overdue job has not processed this loan yet.

        BigDecimal previousFine = loan.getFineAmount();

        BigDecimal finalFine = fineCalculator
                .calculate(
                        loan.getDueAt(),
                        now
                )
                .max(previousFine);

// Finalize the fine at the time of return.
        loan.updateFine(finalFine);

        if (finalFine.compareTo(previousFine) > 0) {

            // The fine calculation is an automatic system action,
            // even when a librarian initiates the return.
            auditService.recordSystem(
                    AuditAction.FINE_UPDATED,
                    AuditResourceType.FINE,
                    loanId,
                    Map.of(
                            "userId", reference.getUserId(),
                            "previousAmount", previousFine,
                            "newAmount", finalFine,
                            "reason", "LOAN_RETURN"
                    )
            );
        }


        loan.markReturned(now);

        // Release the returned copy before checking the queue.
        book.returnCopy();

        loanRepository.flush();

        // Waiting users have priority over general borrowers.
        reservationAllocationService.rebalance(book, now);

        loanRepository.flush();


        // Preserve the final return state and the calculated fine
        // in the same transaction as the inventory changes.
        auditService.record(
                AuditAction.LOAN_RETURNED,
                AuditResourceType.LOAN,
                loanId,
                Map.of(
                        "userId", reference.getUserId(),
                        "bookId", reference.getBookId(),
                        "returnedAt", loan.getReturnedAt(),
                        "fineAmount", loan.getFineAmount()
                )
        );


        // Invalidate cached catalog data only after all inventory
        // and reservation changes have been prepared.
        catalogVersionService.increment();

        return LoanMapper.toResponse(loan, now);
    }


    public PageResponse<LoanResponse> getMyLoans(String username, Pageable pageable) {

        Instant now = Instant.now();

        var page = loanRepository.findAllByUserUsername(username, pageable).map(loan -> LoanMapper.toResponse(loan, now));

        return PageResponse.from(page);
    }

    private Book findBookForUpdate(Long bookId) {

        return bookRepository.findActiveByIdForUpdate(bookId).orElseThrow(() -> new ResourceNotFoundException("Book not found with id: " + bookId));
    }

    private ResourceNotFoundException loanNotFound(Long loanId) {

        return new ResourceNotFoundException("Loan not found with id: " + loanId);
    }
}
