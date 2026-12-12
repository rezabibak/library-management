
package com.library_management.reservation.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.catalog.entity.Book;

import com.library_management.reservation.entity.Reservation;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ReservationAllocationService {

    private final ReservationRepository reservationRepository;

    private final Duration allocationTtl;

    private final AuditService auditService;

    public ReservationAllocationService(
            ReservationRepository reservationRepository,

            AuditService auditService,

            @Value("${app.reservation.allocation-ttl}")
            Duration allocationTtl) {

        if (allocationTtl.isNegative()
                || allocationTtl.isZero()) {

            throw new IllegalArgumentException(
                    "Allocation TTL must be positive"
            );
        }

        this.reservationRepository =
                reservationRepository;

        this.auditService = auditService;

        this.allocationTtl = allocationTtl;
    }

    /**
     * Releases expired allocations and assigns available
     * copies to waiting users in FIFO order.
     * <p>
     * The caller must hold a pessimistic write lock
     * on the book before invoking this method.
     */
    public boolean rebalance(
            Book book,
            Instant now) {

        boolean inventoryChanged = false;

        var expiredReservations =
                reservationRepository
                        .findAllByBookIdAndStatusAndExpiresAtLessThanEqualOrderByExpiresAtAscIdAsc(
                                book.getId(),
                                ReservationStatus.ALLOCATED,
                                now
                        );


// Release expired allocations and preserve their history.
        for (Reservation reservation : expiredReservations) {

            reservation.expire(now);

            book.returnCopy();

            auditService.recordSystem(
                    AuditAction.RESERVATION_EXPIRED,
                    AuditResourceType.RESERVATION,
                    reservation.getId(),
                    Map.of(
                            "userId",
                            reservation.getUser().getId(),

                            "bookId",
                            book.getId(),

                            "expiresAt",
                            reservation.getExpiresAt(),

                            "processedAt",
                            now
                    )
            );

            inventoryChanged = true;
        }


        // Persist state transitions before querying the queue.
        if (!expiredReservations.isEmpty()) {

            reservationRepository.flush();
        }

        // Allocate every free copy to the next waiting user.
        while (book.isAvailable()) {

            var nextReservation =
                    reservationRepository
                            .findFirstByBookIdAndStatusOrderByCreatedAtAscIdAsc(
                                    book.getId(),
                                    ReservationStatus.WAITING
                            );

            if (nextReservation.isEmpty()) {
                break;
            }

            Reservation reservation =
                    nextReservation.get();

            // A reserved copy is no longer available
            // for general borrowing.
            book.borrowCopy();

            reservation.allocate(
                    now,
                    allocationTtl
            );


            // Record which user received the physical copy
            // and the deadline for completing the loan.
            auditService.recordSystem(
                    AuditAction.RESERVATION_ALLOCATED,
                    AuditResourceType.RESERVATION,
                    reservation.getId(),
                    Map.of(
                            "userId",
                            reservation.getUser().getId(),

                            "bookId",
                            book.getId(),

                            "allocatedAt",
                            reservation.getAllocatedAt(),

                            "expiresAt",
                            reservation.getExpiresAt()
                    )
            );


            // Flush the transition so the next iteration
            // cannot select the same waiting reservation.
            reservationRepository.flush();

            inventoryChanged = true;
        }

        return inventoryChanged;
    }

    /**
     * Releases a previously allocated copy and gives
     * waiting reservations priority over general borrowers.
     */
    public void releaseAllocatedCopy(
            Book book,
            Instant now) {

        book.returnCopy();

        reservationRepository.flush();

        rebalance(book, now);
    }
}
