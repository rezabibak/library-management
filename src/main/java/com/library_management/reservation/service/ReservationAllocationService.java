
package com.library_management.reservation.service;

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

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ReservationAllocationService {

    private final ReservationRepository reservationRepository;

    private final Duration allocationTtl;

    public ReservationAllocationService(
            ReservationRepository reservationRepository,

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

        // Release copies held by expired reservations.
        for (Reservation reservation : expiredReservations) {

            reservation.expire(now);

            book.returnCopy();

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
