
package com.library_management.loan.entity;

import com.library_management.catalog.entity.Book;
import com.library_management.user.entity.User;

import com.library_management.common.exception.ConflictException;

import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "loans")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Loan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "user_id",
            nullable = false
    )
    private User user;

    @ManyToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "book_id",
            nullable = false
    )
    private Book book;

    @Enumerated(EnumType.STRING)
    @Column(
            nullable = false,
            length = 20
    )
    private LoanStatus status;

    @Column(
            name = "borrowed_at",
            nullable = false,
            updatable = false
    )
    private Instant borrowedAt;

    @Column(
            name = "due_at",
            nullable = false
    )
    private Instant dueAt;

    @Column(name = "returned_at")
    private Instant returnedAt;

    @Column(
            name = "fine_amount",
            nullable = false,
            precision = 12,
            scale = 2
    )
    private BigDecimal fineAmount = BigDecimal.ZERO;

    @Column(name = "fine_paid_at")
    private Instant finePaidAt;

    public Loan(
            User user,
            Book book,
            Instant borrowedAt,
            Instant dueAt) {

        if (!dueAt.isAfter(borrowedAt)) {
            throw new IllegalArgumentException("Due date must be after borrowed date");
        }

        this.user = user;
        this.book = book;
        this.borrowedAt = borrowedAt;
        this.dueAt = dueAt;
        this.status = LoanStatus.ACTIVE;
        this.fineAmount = BigDecimal.ZERO;
    }

    public boolean isActive() {
        return status == LoanStatus.ACTIVE;
    }

    public boolean isOverdue(Instant now) {
        return isActive() && now.isAfter(dueAt);
    }

    public boolean hasUnpaidFine() {
        return fineAmount.signum() > 0 && finePaidAt == null;
    }

    public void markReturned(Instant now) {

        if (!isActive()) {
            throw new ConflictException("Loan is already returned");
        }

        if (now.isBefore(borrowedAt)) {
            throw new IllegalArgumentException("Invalid return date");
        }

        this.status = LoanStatus.RETURNED;
        this.returnedAt = now;
    }

    public void updateFine(BigDecimal amount) {

        if (finePaidAt != null) {

            throw new ConflictException(
                    "Fine is already paid"
            );
        }

        if (amount.signum() < 0) {

            throw new IllegalArgumentException(
                    "Fine cannot be negative"
            );
        }

        if (amount.compareTo(fineAmount) < 0) {

            throw new IllegalArgumentException(
                    "Fine cannot be decreased"
            );
        }

        this.fineAmount = amount;
    }


    /**
     * Settles the outstanding fine after the book
     * has been returned to the library.
     */
    public void payFine(Instant now) {

        // A fine cannot be finalized while the loan
        // is still accumulating overdue charges.
        if (status != LoanStatus.RETURNED) {

            throw new ConflictException("Loan must be returned before paying the fine");
        }

        if (fineAmount.signum() <= 0) {

            throw new ConflictException("Loan has no fine to pay");
        }

        // Prevent the same fine from being settled twice.
        if (finePaidAt != null) {

            throw new ConflictException("Fine is already paid");
        }

        if (now.isBefore(returnedAt)) {

            throw new IllegalArgumentException("Payment date cannot be before return date");
        }

        // Keep the original amount for historical records.
        // The payment timestamp marks the fine as settled.
        this.finePaidAt = now;
    }

}
