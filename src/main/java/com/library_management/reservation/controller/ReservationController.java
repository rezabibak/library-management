
package com.library_management.reservation.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.reservation.dto.CreateReservationRequest;
import com.library_management.reservation.dto.ReservationResponse;
import com.library_management.reservation.service.ReservationService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.security.Principal;

@RestController
@RequestMapping("/api/v1/reservations")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class ReservationController {

    private final ReservationService reservationService;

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

    @GetMapping("/{id}")
    public ReservationResponse getReservation(
            Principal principal,
            @PathVariable Long id) {

        return reservationService.getReservation(
                principal.getName(),
                id
        );
    }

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
