
package com.library_management.loan.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class LoanController {

    private final LoanService loanService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LoanResponse borrow(
            Principal principal,
            @Valid @RequestBody BorrowRequest request) {

        return loanService.borrow(
                principal.getName(),
                request.bookId()
        );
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
