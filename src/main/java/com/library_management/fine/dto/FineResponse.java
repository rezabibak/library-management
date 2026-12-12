package com.library_management.fine.dto;

import com.library_management.loan.entity.LoanStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record FineResponse(

        Long loanId,

        Long userId,

        Long bookId,

        String bookTitle,

        LoanStatus loanStatus,

        BigDecimal amount,

        boolean paid,

        Instant dueAt,

        Instant returnedAt,

        Instant paidAt

) {}