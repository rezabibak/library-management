
package com.library_management.loan.controller;

import com.library_management.common.openapi.ApiProblem;
import com.library_management.loan.dto.LibrarianBorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@Tag(
        name = "Librarian - Loans",
        description = "Book delivery and return. Requires LIBRARIAN role."
)
@RestController
@RequestMapping("/api/v1/librarian/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('LIBRARIAN')")
public class LibrarianLoanController {

    private final LoanService loanService;

    private final IdempotencyService idempotencyService;


    @Operation(
            summary = "Create a loan for a library member",
            description = """
                Allows a librarian to register a loan on behalf
                of a regular library member.
                All borrowing restrictions remain applicable.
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
    public ResponseEntity<String> borrowForUser(

            Principal principal,

            @RequestHeader("Idempotency-Key")
            String idempotencyKey,

            @Valid @RequestBody
            LibrarianBorrowRequest request) {

        var result = idempotencyService.execute(
                principal.getName(),
                IdempotencyOperation.LIBRARIAN_BORROW,
                idempotencyKey,
                request,
                201,
                () -> loanService.borrowForUser(
                        request.userId(),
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

    @Operation(
            summary = "Return a borrowed book",
            description = """
                Completes an active loan, calculates its final
                overdue fine and allocates the returned copy
                to the next waiting reservation, if one exists.
                """
    )
    @PostMapping("/{id}/return")
    public LoanResponse returnLoan(
            @PathVariable Long id) {

        return loanService.returnLoan(id);
    }
}
