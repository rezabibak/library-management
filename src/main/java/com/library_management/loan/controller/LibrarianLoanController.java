
package com.library_management.loan.controller;

import com.library_management.loan.dto.LibrarianBorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/librarian/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('LIBRARIAN')")
public class LibrarianLoanController {

    private final LoanService loanService;

    private final IdempotencyService idempotencyService;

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

    @PostMapping("/{id}/return")
    public LoanResponse returnLoan(
            @PathVariable Long id) {

        return loanService.returnLoan(id);
    }
}
