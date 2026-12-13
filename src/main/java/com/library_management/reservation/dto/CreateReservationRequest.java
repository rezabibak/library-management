package com.library_management.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreateReservationRequest(
        @Schema(
                description = "Identifier of an unavailable book",
                example = "1"
        )
        @NotNull
        @Positive
        Long bookId
) {
}
