
package com.library_management.reservation.mapper;

import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.entity.Reservation;

public final class ReservationMapper {

    private ReservationMapper() {
    }

    public static ReservationResponse toResponse(
            Reservation reservation,
            Long queuePosition) {

        return new ReservationResponse(
                reservation.getId(),
                reservation.getUser().getId(),
                reservation.getBook().getId(),
                reservation.getBook().getTitle(),
                reservation.getStatus(),
                reservation.getCreatedAt(),
                reservation.getAllocatedAt(),
                reservation.getExpiresAt(),
                reservation.getCompletedAt(),
                queuePosition
        );
    }
}
