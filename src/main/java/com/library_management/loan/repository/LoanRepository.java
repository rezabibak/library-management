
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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


    // Fetch outstanding fines for the authenticated user.
    // Load the related entities to avoid N+1 queries.
    @EntityGraph(attributePaths = {"user", "book"})
    Page<Loan>
    findAllByUserUsernameAndFineAmountGreaterThanAndFinePaidAtIsNull(
            String username,
            BigDecimal minimumAmount,
            Pageable pageable
    );

    // Allow librarians to inspect outstanding fines
    // belonging to a specific library member.
    @EntityGraph(attributePaths = {"user", "book"})
    Page<Loan>
    findAllByUserIdAndFineAmountGreaterThanAndFinePaidAtIsNull(
            Long userId,
            BigDecimal minimumAmount,
            Pageable pageable
    );

    // Return only candidate IDs so scheduled processing
    // does not load every overdue loan into memory.
    @Query("""
        SELECT l.id
        FROM Loan l
        WHERE l.status = :status
          AND l.dueAt < :now
        ORDER BY l.id ASC
        """)
    List<Long> findOverdueLoanIds(
            @Param("status") LoanStatus status,
            @Param("now") Instant now,
            Pageable pageable
    );

    // Keyset pagination prevents already processed loans
    // from blocking subsequent batches.
    @Query("""
        SELECT l.id
        FROM Loan l
        WHERE l.status = :status
          AND l.dueAt < :now
          AND l.id > :afterId
        ORDER BY l.id ASC
        """)
    List<Long> findOverdueLoanIdsAfter(
            @Param("status") LoanStatus status,
            @Param("now") Instant now,
            @Param("afterId") Long afterId,
            Pageable pageable
    );

}
