
package com.library_management.loan.entity;

import com.library_management.catalog.entity.Book;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;

import com.library_management.common.exception.ConflictException;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class LoanTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private static final Instant DUE = NOW.plus(Duration.ofDays(14));

    private User createUser() {
        return new User(
                "ali",
                "ali@example.com",
                "hashed-password",
                Role.USER
        );
    }

    private Book createBook() {
        return new Book(
                "Clean Code",
                "Robert Martin",
                "Programming",
                "9780132350884",
                5
        );
    }

    private Loan createLoan() {

        return new Loan(
                createUser(),
                createBook(),
                NOW,
                DUE
        );
    }

    @Test
    void shouldCreateActiveLoan() {
        Loan loan = createLoan();

        assertEquals(LoanStatus.ACTIVE, loan.getStatus());

        assertEquals(NOW, loan.getBorrowedAt());

        assertEquals(DUE, loan.getDueAt());

        assertNull(loan.getReturnedAt());

        assertEquals(BigDecimal.ZERO, loan.getFineAmount());

        assertTrue(loan.isActive());
    }

    @Test
    void shouldRejectInvalidDueDate() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new Loan(
                        createUser(),
                        createBook(),
                        NOW,
                        NOW.minusSeconds(1)
                )
        );
    }

    @Test
    void shouldNotBeOverdueBeforeDueDate() {
        Loan loan = createLoan();
        assertFalse(loan.isOverdue(DUE.minusSeconds(1)));
    }

    @Test
    void shouldNotBeOverdueExactlyAtDueDate() {
        Loan loan = createLoan();
        assertFalse(loan.isOverdue(DUE));
    }

    @Test
    void shouldBeOverdueAfterDueDate() {
        Loan loan = createLoan();
        assertTrue(loan.isOverdue(DUE.plusSeconds(1)));
    }

    @Test
    void shouldMarkLoanAsReturned() {
        Loan loan = createLoan();
        Instant returnedAt = NOW.plus(Duration.ofDays(2));
        loan.markReturned(returnedAt);
        assertEquals(LoanStatus.RETURNED, loan.getStatus());
        assertEquals(returnedAt, loan.getReturnedAt());
        assertFalse(loan.isActive());
    }

    @Test
    void shouldRejectReturningLoanTwice() {
        Loan loan = createLoan();
        loan.markReturned(NOW.plusSeconds(100));
        assertThrows(
                ConflictException.class,
                () -> loan.markReturned(
                        NOW.plusSeconds(200)
                )
        );
    }

    @Test
    void shouldRejectReturnBeforeBorrowDate() {
        Loan loan = createLoan();
        assertThrows(
                IllegalArgumentException.class,
                () -> loan.markReturned(
                        NOW.minusSeconds(1)
                )
        );
        assertTrue(loan.isActive());
    }

    @Test
    void shouldNotBeOverdueAfterReturn() {
        Loan loan = createLoan();
        loan.markReturned(NOW.plusSeconds(100));
        assertFalse(loan.isOverdue(DUE.plusSeconds(100)));
    }

    @Test
    void shouldNotHaveUnpaidFineInitially() {
        Loan loan = createLoan();
        assertFalse(loan.hasUnpaidFine());
    }


    @Test
    void shouldSettleOutstandingFine() {

        Loan loan = createLoan();

        Instant returnedAt = DUE.plusSeconds(60);

        loan.updateFine(new BigDecimal("5.00"));

        loan.markReturned(returnedAt);

        Instant paidAt = returnedAt.plusSeconds(100);

        loan.payFine(paidAt);

        // Payment must preserve the original fine amount.
        assertEquals(
                new BigDecimal("5.00"),
                loan.getFineAmount()
        );

        assertEquals(
                paidAt,
                loan.getFinePaidAt()
        );

        assertFalse(loan.hasUnpaidFine());
    }

    @Test
    void shouldRejectPayingFineBeforeReturn() {

        Loan loan = createLoan();

        loan.updateFine(new BigDecimal("5.00"));

        assertThrows(
                ConflictException.class,
                () -> loan.payFine(DUE.plusSeconds(60))
        );

        assertNull(loan.getFinePaidAt());
    }

    @Test
    void shouldRejectPaymentWhenLoanHasNoFine() {

        Loan loan = createLoan();

        loan.markReturned(NOW.plusSeconds(60));

        assertThrows(
                ConflictException.class,
                () -> loan.payFine(NOW.plusSeconds(120))
        );
    }

    @Test
    void shouldRejectDuplicateFinePayment() {

        Loan loan = createLoan();

        loan.updateFine(new BigDecimal("5.00"));

        loan.markReturned(DUE.plusSeconds(60));

        Instant firstPayment = DUE.plusSeconds(120);

        loan.payFine(firstPayment);

        assertThrows(
                ConflictException.class,
                () -> loan.payFine(
                        DUE.plusSeconds(180)
                )
        );

        // A duplicate payment must not overwrite
        // the original payment timestamp.
        assertEquals(
                firstPayment,
                loan.getFinePaidAt()
        );
    }

    @Test
    void shouldRejectPaymentBeforeReturnDate() {

        Loan loan = createLoan();

        loan.updateFine(new BigDecimal("5.00"));

        loan.markReturned(DUE.plusSeconds(60));

        assertThrows(
                IllegalArgumentException.class,
                () -> loan.payFine(DUE)
        );

        assertTrue(loan.hasUnpaidFine());
    }

    @Test
    void shouldRejectFineUpdateAfterPayment() {

        Loan loan = createLoan();

        loan.updateFine(new BigDecimal("5.00"));

        loan.markReturned(DUE.plusSeconds(60));

        loan.payFine(DUE.plusSeconds(120));

        // Settled fines are immutable.
        assertThrows(
                ConflictException.class,
                () -> loan.updateFine(
                        new BigDecimal("10.00")
                )
        );

        assertEquals(
                new BigDecimal("5.00"),
                loan.getFineAmount()
        );
    }

}
