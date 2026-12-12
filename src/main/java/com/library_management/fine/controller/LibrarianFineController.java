
package com.library_management.fine.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;

import com.library_management.fine.dto.FineResponse;
import com.library_management.fine.service.FineService;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/librarian/fines")
@RequiredArgsConstructor
@PreAuthorize("hasRole('LIBRARIAN')")
public class LibrarianFineController {

    private final FineService fineService;

    private final IdempotencyService idempotencyService;

    @GetMapping("/users/{userId}")
    public PageResponse<FineResponse> getUserUnpaidFines(
            @PathVariable Long userId,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size) {

        if (page < 0 || size < 1 || size > 100) {

            throw new IllegalArgumentException(
                    "Invalid pagination parameters"
            );
        }

        var pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("dueAt"),
                        Sort.Order.desc("id")
                )
        );

        return fineService.getUserUnpaidFines(
                userId,
                pageable
        );
    }

    @PostMapping("/{loanId}/pay")
    public ResponseEntity<String> payFine(
            Principal principal,

            @PathVariable Long loanId,

            @RequestHeader("Idempotency-Key")
            String idempotencyKey) {

        // Include the path variable in the request fingerprint
        // because this endpoint has no request body.
        var request = Map.of("loanId", loanId);

        // Store the payment and its original response
        // within the same database transaction.
        var result = idempotencyService.execute(
                principal.getName(),
                IdempotencyOperation.PAY_FINE,
                idempotencyKey,
                request,
                200,
                () -> fineService.payFine(loanId)
        );

        return ResponseEntity
                .status(result.status())
                .contentType(MediaType.APPLICATION_JSON)
                .header(
                        "Idempotency-Replayed",
                        Boolean.toString(result.replayed())
                )
                .body(result.body());
    }
}
