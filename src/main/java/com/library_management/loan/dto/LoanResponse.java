package com.library_management.loan.dto;

import com.library_management.loan.entity.LoanStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record LoanResponse(

        Long id,

        Long userId,

        Long bookId,

        String bookTitle,

        LoanStatus status,

        Instant borrowedAt,

        Instant dueAt,

        Instant returnedAt,

        boolean overdue,

        BigDecimal fineAmount,

        boolean finePaid

) {}