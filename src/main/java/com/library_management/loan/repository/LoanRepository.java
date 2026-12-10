
package com.library_management.loan.repository;

import com.library_management.loan.entity.Loan;
import com.library_management.loan.entity.LoanStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface LoanRepository
        extends JpaRepository<Loan, Long> {

    long countByUserIdAndStatus(Long userId, LoanStatus status);

    boolean existsByUserIdAndBookIdAndStatus(Long userId, Long bookId, LoanStatus status);

    boolean existsByUserIdAndStatusAndDueAtBefore(Long userId, LoanStatus status, Instant now);

    boolean existsByBookIdAndStatus(Long bookId, LoanStatus status);

    @Query("""
            SELECT CASE WHEN COUNT(l) > 0
                        THEN true
                        ELSE false
                   END
            FROM Loan l
            WHERE l.user.id = :userId
              AND l.fineAmount > 0
              AND l.finePaidAt IS NULL
            """)
    boolean existsUnpaidFineByUserId(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT l
            FROM Loan l
            WHERE l.id = :id
            """)
    Optional<Loan> findByIdForUpdate(@Param("id") Long id);

    interface LoanReference {

        Long getUserId();

        Long getBookId();
    }

    @Query("""
        SELECT l.user.id AS userId,
               l.book.id AS bookId
        FROM Loan l
        WHERE l.id = :id
        """)
    Optional<LoanReference> findReferenceById(
            @Param("id") Long id
    );

    @EntityGraph(attributePaths = {"book", "user"})
    Page<Loan> findAllByUserUsername(
            String username,
            Pageable pageable
    );
}
