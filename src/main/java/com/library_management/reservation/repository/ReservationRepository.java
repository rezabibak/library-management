
package com.library_management.reservation.repository;

import com.library_management.reservation.entity.Reservation;
import com.library_management.reservation.entity.ReservationStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository
        extends JpaRepository<Reservation, Long> {

    boolean existsByUserIdAndBookIdAndStatusIn(
            Long userId,
            Long bookId,
            Collection<ReservationStatus> statuses
    );

    boolean existsByBookIdAndStatusIn(
            Long bookId,
            Collection<ReservationStatus> statuses
    );

    long countByBookIdAndStatus(
            Long bookId,
            ReservationStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Reservation>
    findFirstByBookIdAndStatusOrderByCreatedAtAscIdAsc(
            Long bookId,
            ReservationStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM Reservation r
            WHERE r.id = :id
            """)
    Optional<Reservation> findByIdForUpdate(
            @Param("id") Long id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Reservation> findByUserIdAndBookIdAndStatus(
            Long userId,
            Long bookId,
            ReservationStatus status
    );

    @Query("""
            SELECT r.id
            FROM Reservation r
            WHERE r.status = :status
              AND r.expiresAt <= :now
            ORDER BY r.expiresAt ASC, r.id ASC
            """)
    List<Long> findExpiredReservationIds(
            @Param("status") ReservationStatus status,
            @Param("now") Instant now,
            Pageable pageable
    );

    @EntityGraph(attributePaths = {"book", "user"})
    Page<Reservation> findAllByUserUsername(
            String username,
            Pageable pageable
    );

    interface ReservationReference {

        Long getUserId();

        Long getBookId();
    }

    @Query("""
            SELECT r.user.id AS userId,
                   r.book.id AS bookId
            FROM Reservation r
            WHERE r.id = :id
            """)
    Optional<ReservationReference> findReferenceById(
            @Param("id") Long id
    );
}
