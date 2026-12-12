
package com.library_management.reservation.service;

import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.repository.BookRepository;

import com.library_management.common.time.DatabaseClock;

import com.library_management.reservation.repository.ReservationRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReservationExpirationService {

    private final ReservationRepository reservationRepository;

    private final BookRepository bookRepository;

    private final ReservationAllocationService
            reservationAllocationService;

    private final CatalogVersionService catalogVersionService;

    private final DatabaseClock databaseClock;

    /**
     * Processes expiration for one reservation.
     * The operation is safe to retry if another worker
     * has already processed the same reservation.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean expireReservation(Long reservationId) {

        var reference = reservationRepository
                .findReferenceById(reservationId);

        if (reference.isEmpty()) {

            return false;
        }

        // Lock the book before locking its reservations.
        var lockedBook = bookRepository
                .findActiveByIdForUpdate(
                        reference.get().getBookId()
                );

        if (lockedBook.isEmpty()) {

            return false;
        }

        var reservation = reservationRepository
                .findByIdForUpdate(reservationId);

        if (reservation.isEmpty()) {

            return false;
        }

        var now = databaseClock.now();

        // Recheck the current state after acquiring locks.
        // The reservation may already have been fulfilled,
        // cancelled or expired by another transaction.
        if (!reservation.get().isExpired(now)) {

            return false;
        }

        // Rebalance handles all expired allocations
        // belonging to the locked book.
        reservationAllocationService.rebalance(
                lockedBook.get(),
                now
        );

        reservationRepository.flush();

        catalogVersionService.increment();

        return true;
    }
}
