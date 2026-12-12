
package com.library_management.reservation.entity;

import com.library_management.catalog.entity.Book;
import com.library_management.user.entity.User;
import com.library_management.user.entity.Role;

import com.library_management.common.exception.ConflictException;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class ReservationTest {

    private static final Instant NOW =
            Instant.parse("2026-01-01T10:00:00Z");

    private static final Duration TTL =
            Duration.ofHours(24);

    private Reservation createReservation() {

        User user = new User(
                "ali",
                "ali@example.com",
                "hashed-password",
                Role.USER
        );

        Book book = new Book(
                "Clean Code",
                "Robert Martin",
                "Programming",
                "9780132350884",
                1
        );

        return new Reservation(
                user,
                book,
                NOW
        );
    }

    private Reservation createAllocatedReservation() {

        Reservation reservation = createReservation();

        reservation.allocate(NOW, TTL);

        return reservation;
    }

    @Test
    void shouldCreateWaitingReservation() {

        Reservation reservation = createReservation();

        assertEquals(
                ReservationStatus.WAITING,
                reservation.getStatus()
        );

        assertEquals(NOW, reservation.getCreatedAt());

        assertTrue(reservation.isWaiting());

        assertTrue(reservation.isActive());

        assertNull(reservation.getAllocatedAt());

        assertNull(reservation.getExpiresAt());
    }

    @Test
    void shouldAllocateWaitingReservation() {

        Reservation reservation = createReservation();

        reservation.allocate(NOW, TTL);

        assertEquals(
                ReservationStatus.ALLOCATED,
                reservation.getStatus()
        );

        assertEquals(
                NOW,
                reservation.getAllocatedAt()
        );

        assertEquals(
                NOW.plus(TTL),
                reservation.getExpiresAt()
        );

        assertTrue(reservation.isActive());
    }

    @Test
    void shouldRejectDoubleAllocation() {

        Reservation reservation =
                createAllocatedReservation();

        assertThrows(
                ConflictException.class,
                () -> reservation.allocate(
                        NOW.plusSeconds(10),
                        TTL
                )
        );
    }

    @Test
    void shouldRejectNonPositiveAllocationTtl() {

        Reservation reservation = createReservation();

        assertThrows(
                IllegalArgumentException.class,
                () -> reservation.allocate(
                        NOW,
                        Duration.ZERO
                )
        );

        assertTrue(reservation.isWaiting());
    }

    @Test
    void shouldNotBeExpiredBeforeDeadline() {

        Reservation reservation =
                createAllocatedReservation();

        assertFalse(
                reservation.isExpired(
                        NOW.plus(TTL).minusSeconds(1)
                )
        );
    }

    @Test
    void shouldBeExpiredExactlyAtDeadline() {

        Reservation reservation =
                createAllocatedReservation();

        assertTrue(
                reservation.isExpired(
                        NOW.plus(TTL)
                )
        );
    }

    @Test
    void shouldFulfillAllocatedReservation() {

        Reservation reservation =
                createAllocatedReservation();

        Instant completedAt =
                NOW.plus(Duration.ofHours(1));

        reservation.fulfill(completedAt);

        assertEquals(
                ReservationStatus.FULFILLED,
                reservation.getStatus()
        );

        assertEquals(
                completedAt,
                reservation.getCompletedAt()
        );

        assertFalse(reservation.isActive());
    }

    @Test
    void shouldRejectFulfillingWaitingReservation() {

        Reservation reservation = createReservation();

        assertThrows(
                ConflictException.class,
                () -> reservation.fulfill(NOW)
        );
    }

    @Test
    void shouldRejectFulfillingExpiredReservation() {

        Reservation reservation =
                createAllocatedReservation();

        assertThrows(
                ConflictException.class,
                () -> reservation.fulfill(
                        NOW.plus(TTL)
                )
        );
    }

    @Test
    void shouldExpireAllocatedReservation() {

        Reservation reservation =
                createAllocatedReservation();

        Instant expiredAt = NOW.plus(TTL);

        reservation.expire(expiredAt);

        assertEquals(
                ReservationStatus.EXPIRED,
                reservation.getStatus()
        );

        assertEquals(
                expiredAt,
                reservation.getCompletedAt()
        );

        assertFalse(reservation.isActive());
    }

    @Test
    void shouldRejectExpirationBeforeDeadline() {

        Reservation reservation =
                createAllocatedReservation();

        assertThrows(
                ConflictException.class,
                () -> reservation.expire(
                        NOW.plusSeconds(60)
                )
        );

        assertTrue(reservation.isAllocated());
    }

    @Test
    void shouldCancelWaitingReservation() {

        Reservation reservation = createReservation();

        reservation.cancel(NOW.plusSeconds(60));

        assertEquals(
                ReservationStatus.CANCELLED,
                reservation.getStatus()
        );

        assertNotNull(
                reservation.getCompletedAt()
        );

        assertFalse(reservation.isActive());
    }

    @Test
    void shouldCancelAllocatedReservation() {

        Reservation reservation =
                createAllocatedReservation();

        reservation.cancel(NOW.plusSeconds(60));

        assertEquals(
                ReservationStatus.CANCELLED,
                reservation.getStatus()
        );

        assertFalse(reservation.isActive());
    }

    @Test
    void shouldRejectCancellingCompletedReservation() {

        Reservation reservation =
                createAllocatedReservation();

        reservation.fulfill(NOW.plusSeconds(60));

        assertThrows(
                ConflictException.class,
                () -> reservation.cancel(
                        NOW.plusSeconds(120)
                )
        );
    }

    @Test
    void shouldRejectAllocationBeforeCreationTime() {

        Reservation reservation = createReservation();

        assertThrows(
                IllegalArgumentException.class,
                () -> reservation.allocate(
                        NOW.minusSeconds(1),
                        TTL
                )
        );

        assertTrue(reservation.isWaiting());
    }
}
