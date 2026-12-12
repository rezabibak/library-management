package com.library_management.reservation.dto;

import com.library_management.reservation.entity.ReservationStatus;

import java.time.Instant;

public record ReservationResponse(

        Long id,

        Long userId,

        Long bookId,

        String bookTitle,

        ReservationStatus status,

        Instant createdAt,

        Instant allocatedAt,

        Instant expiresAt,

        Instant completedAt,

        Long queuePosition

) {}