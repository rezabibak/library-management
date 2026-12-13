
package com.library_management.fine.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;

import com.library_management.common.openapi.ApiProblem;
import com.library_management.fine.dto.FineResponse;
import com.library_management.fine.service.FineService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@Tag(
        name = "Librarian - Fines",
        description = "Fine inspection and settlement. Requires LIBRARIAN role."
)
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


    @Operation(
            summary = "Settle an outstanding fine",
            description = """
                Records a full fine settlement after the
                associated book has been returned.

                Only librarians can perform this operation.

                Successful responses are stored for safe
                replay using the Idempotency-Key header.
                """
    )
    @ApiResponses({

            @ApiResponse(
                    responseCode = "200",
                    description = "Fine settled or previous response replayed",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    implementation = FineResponse.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "404",
                    description = "Loan not found",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "409",
                    description = "Fine cannot be settled or is already paid",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            )
    })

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
