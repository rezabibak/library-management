package com.library_management.loan.mapper;

import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.entity.Loan;

import java.time.Instant;

public final class LoanMapper {

    private LoanMapper() {
    }

    public static LoanResponse toResponse(
            Loan loan,
            Instant now) {

        return new LoanResponse(
                loan.getId(),
                loan.getUser().getId(),
                loan.getBook().getId(),
                loan.getBook().getTitle(),
                loan.getStatus(),
                loan.getBorrowedAt(),
                loan.getDueAt(),
                loan.getReturnedAt(),
                loan.isOverdue(now),
                loan.getFineAmount(),
                loan.getFinePaidAt() != null
        );
    }
}