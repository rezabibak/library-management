
package com.library_management.loan.service;

import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.dto.PageResponse;

import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.entity.Loan;
import com.library_management.loan.mapper.LoanMapper;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.user.entity.User;
import com.library_management.user.entity.Role;
import com.library_management.user.repository.UserRepository;

import com.library_management.common.exception.BusinessRuleException;
import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

@Service
@Transactional(readOnly = true)
public class LoanService {

    private final LoanRepository loanRepository;

    private final UserRepository userRepository;

    private final BookRepository bookRepository;

    private final LoanPolicy loanPolicy;

    private final CatalogVersionService catalogVersionService;

    private final FineCalculator fineCalculator;

    private final Duration loanDuration;

    public LoanService(
            LoanRepository loanRepository,
            UserRepository userRepository,
            BookRepository bookRepository,
            LoanPolicy loanPolicy,
            CatalogVersionService catalogVersionService,
            FineCalculator fineCalculator,
            @Value("${app.loan.duration}")
            Duration loanDuration) {

        if (loanDuration.isZero()
                || loanDuration.isNegative()) {

            throw new IllegalArgumentException(
                    "Loan duration must be positive"
            );
        }

        this.loanRepository = loanRepository;
        this.userRepository = userRepository;
        this.bookRepository = bookRepository;
        this.loanPolicy = loanPolicy;
        this.catalogVersionService = catalogVersionService;
        this.fineCalculator = fineCalculator;
        this.loanDuration = loanDuration;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse borrow(
            String username,
            Long bookId) {

        // 1. Lock user
        User user = userRepository
                .findByUsernameForUpdate(username)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found"
                        )
                );

        return createLoan(user, bookId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse borrowForUser(
            Long userId,
            Long bookId) {

        // 1. Lock user
        User user = userRepository
                .findByIdForUpdate(userId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found"
                        )
                );

        return createLoan(user, bookId);
    }

    private LoanResponse createLoan(
            User user,
            Long bookId) {

        if (!user.isEnabled()) {

            throw new BusinessRuleException(
                    "User account is disabled"
            );
        }

        if (user.getRole() != Role.USER) {

            throw new BusinessRuleException(
                    "Only regular users can borrow books"
            );
        }

        // 2. Lock book
        Book book = findBookForUpdate(bookId);

        Instant now = Instant.now();

        // 3. Check business rules
        loanPolicy.validateBorrowing(
                user.getId(),
                bookId,
                now
        );

        // 4. Decrease available stock
        book.borrowCopy();

        // 5. Create loan
        Loan loan = new Loan(
                user,
                book,
                now,
                now.plus(loanDuration)
        );

        Loan savedLoan =
                loanRepository.saveAndFlush(loan);

        // 6. Invalidate catalog cache
        catalogVersionService.increment();

        return LoanMapper.toResponse(
                savedLoan,
                now
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LoanResponse returnLoan(Long loanId) {

        // Read immutable foreign keys only
        LoanRepository.LoanReference reference =
                loanRepository
                        .findReferenceById(loanId)
                        .orElseThrow(() ->
                                loanNotFound(loanId)
                        );

        // 1. Lock user
        userRepository
                .findByIdForUpdate(
                        reference.getUserId()
                )
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found"
                        )
                );

        // 2. Lock book
        Book book = findBookForUpdate(
                reference.getBookId()
        );

        // 3. Lock loan
        Loan loan = loanRepository
                .findByIdForUpdate(loanId)
                .orElseThrow(() ->
                        loanNotFound(loanId)
                );

        if (!loan.isActive()) {

            throw new ConflictException(
                    "Loan is already returned"
            );
        }

        Instant now = Instant.now();

        // 4. Calculate final fine
        loan.updateFine(
                fineCalculator.calculate(
                        loan.getDueAt(),
                        now
                ).max(loan.getFineAmount())
        );

        // 5. Mark loan as returned
        loan.markReturned(now);

        // 6. Restore inventory
        book.returnCopy();

        // Flush all managed entity changes
        loanRepository.flush();

        // 7. Invalidate catalog cache
        catalogVersionService.increment();

        return LoanMapper.toResponse(
                loan,
                now
        );
    }

    public PageResponse<LoanResponse> getMyLoans(
            String username,
            Pageable pageable) {

        Instant now = Instant.now();

        var page = loanRepository
                .findAllByUserUsername(
                        username,
                        pageable
                )
                .map(loan ->
                        LoanMapper.toResponse(
                                loan,
                                now
                        )
                );

        return PageResponse.from(page);
    }

    private Book findBookForUpdate(Long bookId) {

        return bookRepository
                .findActiveByIdForUpdate(bookId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Book not found with id: "
                                        + bookId
                        )
                );
    }

    private ResourceNotFoundException loanNotFound(
            Long loanId) {

        return new ResourceNotFoundException(
                "Loan not found with id: " + loanId
        );
    }
}
