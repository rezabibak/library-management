
package com.library_management.loan.controller;

import com.library_management.loan.dto.LibrarianBorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/librarian/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('LIBRARIAN')")
public class LibrarianLoanController {

    private final LoanService loanService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LoanResponse borrowForUser(
            @Valid @RequestBody
            LibrarianBorrowRequest request) {

        return loanService.borrowForUser(
                request.userId(),
                request.bookId()
        );
    }

    @PostMapping("/{id}/return")
    public LoanResponse returnLoan(
            @PathVariable Long id) {

        return loanService.returnLoan(id);
    }
}
