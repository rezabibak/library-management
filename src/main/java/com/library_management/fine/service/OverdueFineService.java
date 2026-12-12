
package com.library_management.fine.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.common.time.DatabaseClock;

import com.library_management.loan.entity.Loan;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.FineCalculator;

import com.library_management.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OverdueFineService {

    private final LoanRepository loanRepository;

    private final UserRepository userRepository;

    private final FineCalculator fineCalculator;

    private final DatabaseClock databaseClock;

    private final AuditService auditService;

    /**
     * Recalculates the accumulated fine for one overdue loan.
     * <p>
     * Returns true only when the stored amount changes.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean recalculateFine(Long loanId) {

        var reference = loanRepository
                .findReferenceById(loanId);

        if (reference.isEmpty()) {
            return false;
        }

        // Maintain the same lock order used by
        // borrowing, returning and fine settlement.
        var user = userRepository
                .findByIdForUpdate(
                        reference.get().getUserId()
                );

        if (user.isEmpty()) {
            return false;
        }

        var lockedLoan = loanRepository
                .findByIdForUpdate(loanId);

        if (lockedLoan.isEmpty()) {
            return false;
        }

        Loan loan = lockedLoan.get();

        var now = databaseClock.now();

        // The loan may have been returned after the job
        // selected its ID. Always recheck after locking.
        if (!loan.isOverdue(now)) {

            return false;
        }

        var calculatedAmount =
                fineCalculator.calculate(
                        loan.getDueAt(),
                        now
                );

        // Recalculate the cumulative amount instead of
        // adding a new daily charge on every execution.
        if (calculatedAmount.compareTo(
                loan.getFineAmount()) <= 0) {

            return false;
        }


        BigDecimal previousAmount =
                loan.getFineAmount();

        loan.updateFine(calculatedAmount);

        loanRepository.flush();

        // Record only actual fine changes to avoid duplicate
        // audit entries when the scheduled job runs again.
        auditService.recordSystem(
                AuditAction.FINE_UPDATED,
                AuditResourceType.FINE,
                loanId,
                Map.of(
                        "userId", reference.get().getUserId(),
                        "previousAmount", previousAmount,
                        "newAmount", calculatedAmount,
                        "reason", "SCHEDULED_RECALCULATION"
                )
        );

        return true;

    }
}
