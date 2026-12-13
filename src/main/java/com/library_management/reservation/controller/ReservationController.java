
package com.library_management.reservation.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.openapi.ApiProblem;
import com.library_management.reservation.dto.CreateReservationRequest;
import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.service.ReservationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.security.Principal;

@Tag(
        name = "Reservations",
        description = "FIFO reservation queue and allocation management"
)
@RestController
@RequestMapping("/api/v1/reservations")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class ReservationController {

    private final ReservationService reservationService;

    @Operation(
            summary = "Join the FIFO reservation queue",
            description = """
                    Creates a waiting reservation when no physical
                    copy is available for general borrowing.
                    
                    Each user can have only one active reservation
                    for the same book.
                    """
    )
    @ApiResponses({

            @ApiResponse(
                    responseCode = "201",
                    description = "Reservation created",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    implementation = ReservationResponse.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "404",
                    description = "Book not found",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "409",
                    description = "Book availability or duplicate reservation conflict",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "422",
                    description = "Reservation policy violation",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            )
    })
    @PostMapping
    public ResponseEntity<ReservationResponse> createReservation(
            Principal principal,

            @Valid @RequestBody
            CreateReservationRequest request) {

        // Always use the authenticated user's identity
        // rather than accepting a user ID from the request body.
        ReservationResponse response =
                reservationService.createReservation(
                        principal.getName(),
                        request.bookId()
                );

        return ResponseEntity.created(URI.create("/api/v1/reservations/" + response.id())).body(response);
    }

    @Operation(
            summary = "List personal reservations",
            description = """
                    Returns a paginated reservation history.
                    Queue positions are available through the
                    reservation details endpoint.
                    """
    )
    @GetMapping("/me")
    public PageResponse<ReservationResponse> getMyReservations(
            Principal principal,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size) {

        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Invalid pagination parameters");
        }

        // Add the ID as a secondary sort field
        // to ensure deterministic pagination.
        var pageable = PageRequest.of(page, size, Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")
                )
        );

        return reservationService.getMyReservations(
                principal.getName(),
                pageable
        );
    }

    @Operation(
            summary = "Get personal reservation details",
            description = """
                    Returns the current reservation status,
                    allocation deadline and queue position
                    when the reservation is waiting.
                    """
    )
    @GetMapping("/{id}")
    public ReservationResponse getReservation(
            Principal principal,
            @PathVariable Long id) {

        return reservationService.getReservation(
                principal.getName(),
                id
        );
    }

    @Operation(
            summary = "Cancel a reservation",
            description = """
                    Cancels an active reservation. If a physical
                    copy has already been allocated, it is released
                    or assigned to the next waiting user.
                    """
    )
    @ApiResponses({

            @ApiResponse(
                    responseCode = "204",
                    description = "Reservation cancelled",
                    content = @Content
            ),

            @ApiResponse(
                    responseCode = "409",
                    description = "Reservation is no longer active",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            )
    })
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> cancelReservation(
            Principal principal,
            @PathVariable Long id) {

        // Cancellation preserves the reservation history.
        reservationService.cancelReservation(
                principal.getName(),
                id
        );

        return ResponseEntity.noContent().build();
    }
}
