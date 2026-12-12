
package com.library_management.loan.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.idempotency.IdempotencyOperation;
import com.library_management.common.idempotency.IdempotencyService;
import com.library_management.loan.dto.BorrowRequest;
import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.service.LoanService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/loans")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class LoanController {

    private final LoanService loanService;
    private final IdempotencyService idempotencyService;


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
