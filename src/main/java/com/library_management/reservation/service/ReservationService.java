
package com.library_management.reservation.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.dto.PageResponse;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.repository.BookRepository;

import com.library_management.common.time.DatabaseClock;
import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.entity.Reservation;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.mapper.ReservationMapper;
import com.library_management.reservation.repository.ReservationRepository;

import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReservationService {

    private static final List<ReservationStatus> ACTIVE_STATUSES =
            List.of(
                    ReservationStatus.WAITING,
                    ReservationStatus.ALLOCATED
            );

    private final ReservationRepository reservationRepository;

    private final UserRepository userRepository;

    private final BookRepository bookRepository;

    private final LoanRepository loanRepository;

    private final DatabaseClock databaseClock;

    private final ReservationAllocationService reservationAllocationService;

    private final CatalogVersionService catalogVersionService;

    private final AuditService auditService;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponse createReservation(
            String username,
            Long bookId) {

        // Follow the same lock order as the borrowing process.
        User user = findUserForUpdate(username);

        validateUser(user);

        // Serialize reservation and inventory changes
        // for the same book.
        Book book = findBookForUpdate(bookId);

        // Process pending allocations before admitting
        // a new user into the waiting queue.
        if (reservationAllocationService.rebalance(
                book,
                databaseClock.now())) {

            reservationRepository.flush();

            catalogVersionService.increment();
        }

        if (book.isAvailable()) {

            throw new ConflictException(
                    "Book is available for borrowing"
            );
        }

        // A book with zero total copies must not create
        // a queue that cannot be fulfilled.
        if (book.getTotalCopies() == 0) {

            throw new ConflictException(
                    "Book has no physical copies"
            );
        }

        // Reservations are only allowed when physical copies
        // are already committed to active loans or allocations.
        boolean hasActiveLoans =
                loanRepository.existsByBookIdAndStatus(
                        bookId,
                        LoanStatus.ACTIVE
                );

        boolean hasAllocatedCopies =
                reservationRepository.existsByBookIdAndStatusIn(
                        bookId,
                        List.of(ReservationStatus.ALLOCATED)
                );

        if (!hasActiveLoans && !hasAllocatedCopies) {

            throw new ConflictException(
                    "Book has no borrowed or allocated copies"
            );
        }

        // Do not allow users to reserve a book
        // they already have on loan.
        if (loanRepository
                .existsByUserIdAndBookIdAndStatus(
                        user.getId(),
                        bookId,
                        LoanStatus.ACTIVE
                )) {

            throw new ConflictException(
                    "User already has an active loan "
                            + "for this book"
            );
        }

        // The user lock protects this check from concurrent
        // requests, while the unique index is a final safeguard.
        if (reservationRepository
                .existsByUserIdAndBookIdAndStatusIn(
                        user.getId(),
                        bookId,
                        ACTIVE_STATUSES
                )) {

            throw new ConflictException(
                    "User already has an active reservation "
                            + "for this book"
            );
        }

        // Use the database clock after acquiring the book lock
        // to avoid clock differences between application instances.
        Instant now = databaseClock.now();

        Reservation reservation = new Reservation(
                user,
                book,
                now
        );

        Reservation saved =
                reservationRepository.saveAndFlush(
                        reservation
                );

        // Record the user's entry into the waiting queue.
        auditService.record(
                AuditAction.RESERVATION_CREATED,
                AuditResourceType.RESERVATION,
                saved.getId(),
                Map.of(
                        "userId", user.getId(),
                        "bookId", bookId,
                        "status", saved.getStatus().name()
                )
        );

        // A waiting reservation does not consume inventory,
        // so catalog cache invalidation is not required.
        return ReservationMapper.toResponse(
                saved,
                calculateQueuePosition(saved)
        );
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public ReservationResponse getReservation(
            String username,
            Long reservationId) {

        // Scope the query to the authenticated user
        // to prevent access to other users' reservations.
        Reservation reservation =
                reservationRepository
                        .findByIdAndUserUsername(
                                reservationId,
                                username
                        )
                        .orElseThrow(() ->
                                reservationNotFound(
                                        reservationId
                                )
                        );

        return ReservationMapper.toResponse(
                reservation,
                calculateQueuePosition(reservation)
        );
    }

    public PageResponse<ReservationResponse> getMyReservations(
            String username,
            Pageable pageable) {

        // Queue positions are omitted from the list endpoint
        // to avoid executing a count query for every reservation.
        var page = reservationRepository
                .findAllByUserUsername(
                        username,
                        pageable
                )
                .map(reservation ->
                        ReservationMapper.toResponse(
                                reservation,
                                null
                        )
                );

        return PageResponse.from(page);
    }


    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancelReservation(
            String username,
            Long reservationId) {

        User user = findUserForUpdate(username);

        var reference = reservationRepository
                .findReferenceById(reservationId)
                .orElseThrow(() ->
                        reservationNotFound(reservationId)
                );

        // Never expose another user's reservation.
        if (!user.getId().equals(
                reference.getUserId())) {

            throw reservationNotFound(reservationId);
        }

        Book book = findBookForUpdate(
                reference.getBookId()
        );

        Reservation reservation =
                reservationRepository
                        .findByIdForUpdate(reservationId)
                        .orElseThrow(() ->
                                reservationNotFound(
                                        reservationId
                                )
                        );

        if (!reservation.isActive()) {

            throw new ConflictException(
                    "Reservation is not active"
            );
        }

        Instant now = databaseClock.now();

        boolean wasAllocated =
                reservation.isAllocated();


        if (reservation.isExpired(now)) {

            reservation.expire(now);

            // An expired reservation must retain its expiration
            // history rather than being recorded as a normal cancel.
            auditService.recordSystem(
                    AuditAction.RESERVATION_EXPIRED,
                    AuditResourceType.RESERVATION,
                    reservationId,
                    Map.of(
                            "userId", user.getId(),
                            "bookId", book.getId(),
                            "expiredAt", now
                    )
            );

        } else {

            reservation.cancel(now);

            auditService.record(
                    AuditAction.RESERVATION_CANCELLED,
                    AuditResourceType.RESERVATION,
                    reservationId,
                    Map.of(
                            "userId", user.getId(),
                            "bookId", book.getId(),
                            "wasAllocated", wasAllocated
                    )
            );
        }


        reservationRepository.flush();

        if (wasAllocated) {

            // Only allocated reservations hold a physical copy.
            // Return the copy and pass it to the next waiting user.
            reservationAllocationService
                    .releaseAllocatedCopy(
                            book,
                            now
                    );

            reservationRepository.flush();

            catalogVersionService.increment();
        }

        // Cancelling a waiting reservation does not change stock.
    }


    private Long calculateQueuePosition(
            Reservation reservation) {

        if (!reservation.isWaiting()) {
            return null;
        }

        long ahead = reservationRepository
                .countReservationsAhead(
                        reservation.getBook().getId(),
                        ReservationStatus.WAITING,
                        reservation.getCreatedAt(),
                        reservation.getId()
                );

        // Queue positions are one-based.
        return ahead + 1;
    }

    private User findUserForUpdate(String username) {

        return userRepository
                .findByUsernameForUpdate(username)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found"
                        )
                );
    }

    private Book findBookForUpdate(Long bookId) {

        return bookRepository
                .findActiveByIdForUpdate(bookId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Book not found with id: "
                                        + bookId
                        )
                );
    }

    private void validateUser(User user) {

        if (!user.isEnabled()) {

            throw new BusinessRuleException(
                    "User account is disabled"
            );
        }

        if (user.getRole() != Role.USER) {

            throw new BusinessRuleException(
                    "Only regular users can reserve books"
            );
        }
    }


    private ResourceNotFoundException reservationNotFound(
            Long reservationId) {

        return new ResourceNotFoundException(
                "Reservation not found with id: "
                        + reservationId
        );
    }
}
