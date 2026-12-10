
package com.library_management.loan.service;

import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoanPolicyTest {

    private static final Long USER_ID = 1L;

    private static final Long BOOK_ID = 2L;

    private static final Instant NOW =
            Instant.parse("2026-01-01T10:00:00Z");

    @Mock
    private LoanRepository loanRepository;

    @InjectMocks
    private LoanPolicy loanPolicy;

    @Test
    void shouldAllowBorrowingWhenAllRulesPass() {

        assertDoesNotThrow(
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );

        verify(loanRepository)
                .existsUnpaidFineByUserId(USER_ID);

        verify(loanRepository)
                .existsByUserIdAndStatusAndDueAtBefore(
                        USER_ID,
                        LoanStatus.ACTIVE,
                        NOW
                );

        verify(loanRepository)
                .countByUserIdAndStatus(
                        USER_ID,
                        LoanStatus.ACTIVE
                );

        verify(loanRepository)
                .existsByUserIdAndBookIdAndStatus(
                        USER_ID,
                        BOOK_ID,
                        LoanStatus.ACTIVE
                );
    }

    @Test
    void shouldRejectUserWithUnpaidFine() {

        when(loanRepository
                .existsUnpaidFineByUserId(USER_ID))
                .thenReturn(true);

        assertThrows(
                BusinessRuleException.class,
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );
        verify(loanRepository).existsUnpaidFineByUserId(USER_ID);
        verifyNoMoreInteractions(loanRepository);
    }

    @Test
    void shouldRejectUserWithOverdueLoan() {

        when(loanRepository
                .existsByUserIdAndStatusAndDueAtBefore(
                        USER_ID,
                        LoanStatus.ACTIVE,
                        NOW
                ))
                .thenReturn(true);

        assertThrows(
                BusinessRuleException.class,
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );

        verify(loanRepository, never())
                .countByUserIdAndStatus(
                        USER_ID,
                        LoanStatus.ACTIVE
                );
    }

    @Test
    void shouldAllowUserWithTwoActiveLoans() {

        when(loanRepository
                .countByUserIdAndStatus(
                        USER_ID,
                        LoanStatus.ACTIVE
                ))
                .thenReturn(2L);

        assertDoesNotThrow(
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );
    }

    @Test
    void shouldRejectUserWithThreeActiveLoans() {

        when(loanRepository
                .countByUserIdAndStatus(
                        USER_ID,
                        LoanStatus.ACTIVE
                ))
                .thenReturn(3L);

        assertThrows(
                BusinessRuleException.class,
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );
    }

    @Test
    void shouldRejectDuplicateActiveLoan() {

        when(loanRepository
                .existsByUserIdAndBookIdAndStatus(
                        USER_ID,
                        BOOK_ID,
                        LoanStatus.ACTIVE
                ))
                .thenReturn(true);

        assertThrows(
                ConflictException.class,
                () -> loanPolicy.validateBorrowing(
                        USER_ID,
                        BOOK_ID,
                        NOW
                )
        );
    }
}
