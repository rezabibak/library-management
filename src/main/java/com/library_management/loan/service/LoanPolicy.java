
package com.library_management.loan.service;

import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@RequiredArgsConstructor
public class LoanPolicy {

    public static final int MAX_ACTIVE_LOANS = 3;

    private final LoanRepository loanRepository;

    public void validateBorrowing(Long userId, Long bookId, Instant now) {

        if (loanRepository.existsUnpaidFineByUserId(userId)) {
            throw new BusinessRuleException("User has unpaid fines");
        }

        if (loanRepository.existsByUserIdAndStatusAndDueAtBefore(userId, LoanStatus.ACTIVE, now)) {
            throw new BusinessRuleException("User has overdue loans");
        }

        long activeLoans = loanRepository.countByUserIdAndStatus(userId, LoanStatus.ACTIVE);

        if (activeLoans >= MAX_ACTIVE_LOANS) {
            throw new BusinessRuleException("Maximum active loan limit reached");
        }

        if (loanRepository.existsByUserIdAndBookIdAndStatus(userId, bookId, LoanStatus.ACTIVE)) {
            throw new ConflictException("User already has an active loan " + "for this book");
        }
    }
}
