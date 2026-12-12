
package com.library_management.reservation.entity;

import com.library_management.catalog.entity.Book;
import com.library_management.user.entity.User;
import com.library_management.common.exception.ConflictException;

import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "reservations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "user_id",
            nullable = false,
            updatable = false
    )
    private User user;

    @ManyToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "book_id",
            nullable = false,
            updatable = false
    )
    private Book book;

    @Enumerated(EnumType.STRING)
    @Column(
            nullable = false,
            length = 20
    )
    private ReservationStatus status;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    @Column(name = "allocated_at")
    private Instant allocatedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    public Reservation(
            User user,
            Book book,
            Instant createdAt) {

        this.user = Objects.requireNonNull(user);
        this.book = Objects.requireNonNull(book);
        this.createdAt =
                Objects.requireNonNull(createdAt);

        this.status = ReservationStatus.WAITING;
    }

    public boolean isWaiting() {

        return status == ReservationStatus.WAITING;
    }

    public boolean isAllocated() {

        return status == ReservationStatus.ALLOCATED;
    }

    public boolean isActive() {

        return isWaiting() || isAllocated();
    }

    public boolean isExpired(Instant now) {

        return isAllocated()
                && !now.isBefore(expiresAt);
    }

    public boolean canBeFulfilled(Instant now) {

        return isAllocated()
                && !now.isBefore(allocatedAt)
                && now.isBefore(expiresAt);
    }

    public void allocate(
            Instant now,
            Duration allocationTtl) {

        if (!isWaiting()) {

            throw new ConflictException(
                    "Only waiting reservations "
                            + "can be allocated"
            );
        }

        if (allocationTtl.isZero()
                || allocationTtl.isNegative()) {

            throw new IllegalArgumentException(
                    "Allocation TTL must be positive"
            );
        }

        validateTransitionTime(now);

        this.status = ReservationStatus.ALLOCATED;

        this.allocatedAt = now;

        this.expiresAt = now.plus(allocationTtl);
    }

    public void fulfill(Instant now) {

        if (!canBeFulfilled(now)) {

            throw new ConflictException(
                    "Reservation cannot be fulfilled"
            );
        }

        this.status = ReservationStatus.FULFILLED;

        this.completedAt = now;
    }

    public void expire(Instant now) {

        if (!isExpired(now)) {

            throw new ConflictException(
                    "Reservation has not expired"
            );
        }

        this.status = ReservationStatus.EXPIRED;

        this.completedAt = now;
    }

    public void cancel(Instant now) {

        if (!isActive()) {

            throw new ConflictException(
                    "Reservation is not active"
            );
        }

        validateTransitionTime(now);

        this.status = ReservationStatus.CANCELLED;

        this.completedAt = now;
    }

    private void validateTransitionTime(Instant now) {

        Objects.requireNonNull(now);

        if (now.isBefore(createdAt)
                || (
                allocatedAt != null
                        && now.isBefore(allocatedAt)
        )) {

            throw new IllegalArgumentException(
                    "Invalid reservation transition time"
            );
        }
    }
}
