
package com.library_management.fine.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.catalog.dto.PageResponse;

import com.library_management.common.exception.ResourceNotFoundException;
import com.library_management.common.time.DatabaseClock;

import com.library_management.fine.dto.FineResponse;
import com.library_management.fine.mapper.FineMapper;

import com.library_management.loan.entity.Loan;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FineService {

    private final LoanRepository loanRepository;

    private final UserRepository userRepository;

    private final DatabaseClock databaseClock;

    private final AuditService auditService;

    public PageResponse<FineResponse> getMyUnpaidFines(
            String username,
            Pageable pageable) {

        // Scope the query to the authenticated user
        // instead of accepting a client-provided user ID.
        var page = loanRepository
                .findAllByUserUsernameAndFineAmountGreaterThanAndFinePaidAtIsNull(
                        username,
                        BigDecimal.ZERO,
                        pageable
                )
                .map(FineMapper::toResponse);

        return PageResponse.from(page);
    }

    public PageResponse<FineResponse> getUserUnpaidFines(
            Long userId,
            Pageable pageable) {

        if (!userRepository.existsById(userId)) {

            throw new ResourceNotFoundException(
                    "User not found with id: " + userId
            );
        }

        var page = loanRepository
                .findAllByUserIdAndFineAmountGreaterThanAndFinePaidAtIsNull(
                        userId,
                        BigDecimal.ZERO,
                        pageable
                )
                .map(FineMapper::toResponse);

        return PageResponse.from(page);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FineResponse payFine(Long loanId) {

        // Read the owner ID without loading the loan
        // into the persistence context before locking.
        var reference = loanRepository
                .findReferenceById(loanId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Loan not found with id: "
                                        + loanId
                        )
                );

        // Lock the user first to serialize fine settlement
        // with concurrent borrowing eligibility checks.
        userRepository
                .findByIdForUpdate(
                        reference.getUserId()
                )
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found"
                        )
                );

        // Lock the loan to prevent concurrent settlements.
        Loan loan = loanRepository
                .findByIdForUpdate(loanId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Loan not found with id: "
                                        + loanId
                        )
                );

        // The domain entity validates the payment
        // and preserves the historical fine amount.
        loan.payFine(databaseClock.now());

        // Persist the payment within the current transaction.
        loanRepository.flush();


        // Preserve the original fine amount and payment time.
        // The actor is the librarian, while userId identifies
        // the library member whose debt was settled.
        auditService.record(
                AuditAction.FINE_PAID,
                AuditResourceType.FINE,
                loanId,
                Map.of(
                        "userId", reference.getUserId(),
                        "amount", loan.getFineAmount(),
                        "paidAt", loan.getFinePaidAt()
                )
        );


        return FineMapper.toResponse(loan);
    }
}
