
package com.library_management.loan.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;
import com.library_management.common.openapi.ApiProblem;
import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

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

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@Tag(
        name = "Loans",
        description = "Personal borrowing operations. Requires USER role."
)
@RestController
@RequestMapping("/api/v1/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class LoanController {

    private final LoanService loanService;
    private final IdempotencyService idempotencyService;



    @Operation(
            summary = "Borrow a book",
            description = """
                Creates a loan for the authenticated user.

                The user must have no outstanding fines,
                no overdue loans and fewer than three active loans.

                If the user owns an allocated reservation,
                the reserved copy is converted into a loan.
                """
    )
    @ApiResponses({

            @ApiResponse(
                    responseCode = "201",
                    description = "Loan created or replayed successfully",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    implementation = LoanResponse.class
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
                    description = "Inventory or duplicate loan conflict",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            ),

            @ApiResponse(
                    responseCode = "422",
                    description = "Borrowing policy violation",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ApiProblem.class
                            )
                    )
            )
    })

    @PostMapping
    public ResponseEntity<String> borrow(
            Principal principal,

            @RequestHeader("Idempotency-Key")
            String idempotencyKey,

            @Valid @RequestBody
            BorrowRequest request) {

        var result = idempotencyService.execute(
                principal.getName(),
                IdempotencyOperation.BORROW,
                idempotencyKey,
                request,
                201,
                () -> loanService.borrow(
                        principal.getName(),
                        request.bookId()
                )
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


    @GetMapping("/me")
    public PageResponse<LoanResponse> getMyLoans(
            Principal principal,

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
                        Sort.Order.desc("borrowedAt"),
                        Sort.Order.desc("id")
                )
        );

        return loanService.getMyLoans(
                principal.getName(),
                pageable
        );
    }
}
